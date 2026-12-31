// MIT License — DynamicGroup 2.3.1 与工作流 scopeNodeCode 的设计器适配。
import { updateEdgePointByAnchors } from '@logicflow/core'
import { prepareDynamicGroupGraph, stripDynamicGroupFields, scopeOwner, validateScopeDrop } from '../../common/js/scopedDynamicGroup.js'
import { readEmbeddedSubProcess, readSubProcessLayouts, updateSubProcessLayout } from './embeddedSubProcess.js'

/**
 * 仅安装于经典设计器。真实节点/边始终保留于 LogicFlow，虚拟边只参与折叠态渲染。
 * defConfig 与图放进同一个原生历史栈，避免独立撤销栈打乱普通编辑的先后顺序。
 */
export function installScopedDynamicGroup(lf, { getConfig, setConfig, warn = () => {}, alignDroppedNodes = () => {} }) {
  const graph = lf.graphModel
  const plugin = lf.extension.dynamicGroup
  const rawGraph = graph.modelToGraphData.bind(graph)
  const rawLoad = graph.graphDataToModel.bind(graph)
  let rebuilding = false
  let deletingMembers = false
  let dragSnapshot = null

  // 插件的几何归属不能修改工作流语义，所有 children 由 scope 与宿主关系计算。
  lf.off('node:drop', plugin.onNodeDrop)
  lf.off('node:dnd-add', plugin.onNodeDndAdd)
  lf.off('selection:drop', plugin.onSelectionDrop)
  lf.off('graph:rendered', plugin.onGraphRendered)

  const configGraph = () => ({ ...stripDynamicGroupFields(rawGraph()), __wfDefConfig: getConfig() })
  graph.modelToGraphData = configGraph
  graph.modelToHistoryData = () => {
    if (graph.nodes.some(model => model.isDragging) || graph.edges.some(model => model.isDragging)) return false
    return configGraph()
  }
  lf.getGraphData = () => stripDynamicGroupFields(rawGraph())

  function syncMembership() {
    if (rebuilding) return
    const data = prepareDynamicGroupGraph(rawGraph())
    plugin.nodeGroupMap.clear()
    data.nodes.forEach(node => {
      const model = lf.getNodeModelById(node.id)
      if (!model?.isGroup) return
      const next = node.properties.children || []
      if (next.length !== model.children.size || next.some(id => !model.children.has(id))) {
        model.children = new Set(next)
      }
      next.forEach(id => plugin.nodeGroupMap.set(id, node.id))
    })
  }

  function restoreCollapsed() {
    syncMembership()
    const layouts = readSubProcessLayouts(getConfig())
    const nodes = rawGraph().nodes
    const byId = new Map(nodes.map(node => [node.id, node]))
    const depth = node => {
      let count = 0
      const seen = new Set()
      while (node && !seen.has(node.id)) {
        seen.add(node.id)
        count++
        node = byId.get(scopeOwner(node, byId))
      }
      return count
    }
    graph.nodes.filter(model => model.isGroup).sort((a, b) => depth(b) - depth(a)).forEach(model => {
      if (layouts[model.id]?.collapsed && !model.isCollapsed) model.toggleCollapse(true)
    })
  }

  function loadGraph(data) {
    if (data && Object.prototype.hasOwnProperty.call(data, '__wfDefConfig')) setConfig(data.__wfDefConfig)
    const prepared = prepareDynamicGroupGraph(data, readSubProcessLayouts(getConfig()))
    prepared.nodes.forEach(node => { if (node.properties.children) node.properties.isCollapsed = false })
    rebuilding = true
    try {
      rawLoad(prepared)
      plugin.onGraphRendered({ data: prepared })
    } finally {
      rebuilding = false
    }
    restoreCollapsed()
    refreshCollapsedEdges()
  }

  graph.graphDataToModel = loadGraph

  const checkpoint = () => {
    const data = graph.modelToHistoryData()
    if (data) lf.history.add(data)
  }
  const rawUndo = lf.undo.bind(lf)
  const rawRedo = lf.redo.bind(lf)
  lf.undo = () => { checkpoint(); rawUndo(); checkpoint() }
  lf.redo = () => { rawRedo(); checkpoint() }

  function refreshCollapsedEdges() {
    // 2.3.1 展开父组时会删掉仍折叠子组的代理边；先把所有组恢复成展开基线，
    // 再按内层到外层重放折叠，确保嵌套组的内部代理边也重新生成。
    const collapsed = graph.nodes.filter(model => model.isGroup && model.isCollapsed)
    const depth = model => {
      let count = 0
      const seen = new Set()
      while (model && !seen.has(model.id)) {
        seen.add(model.id)
        count++
        model = plugin.getGroupByNodeId(model.id)
      }
      return count
    }
    graph.edges.filter(edge => edge.virtual).forEach(edge => {
      plugin.unregisterCollapsedVirtualEdge(edge.id)
      graph.deleteEdgeById(edge.id)
    })
    graph.edges.forEach(edge => { edge.visible = true })
    graph.nodes.forEach(node => { node.visible = true })
    collapsed.forEach(model => {
      model.isCollapsed = false
      model.width = model.expandWidth || model.width
      model.height = model.expandHeight || model.height
      model.setTextPosition?.()
    })
    collapsed.sort((a, b) => depth(b) - depth(a)).forEach(model => model.toggleCollapse(true))
  }

  function toggle(id, collapsed) {
    const model = lf.getNodeModelById(id)
    if (!model?.isGroup || model.isCollapsed === collapsed) return false
    checkpoint()
    syncMembership()
    const width = model.isCollapsed ? model.expandWidth : model.width
    const height = model.isCollapsed ? model.expandHeight : model.height
    setConfig(updateSubProcessLayout(getConfig(), id, { width, height, collapsed }))
    model.toggleCollapse(collapsed)
    refreshCollapsedEdges()
    checkpoint()
    return true
  }

  const rawDeleteNode = lf.deleteNode.bind(lf)
  lf.deleteNode = id => {
    const model = lf.getNodeModelById(id)
    if (!deletingMembers && model) {
      if (model.properties.scopeNodeCode && ['start', 'end'].includes(model.type)) {
        warn('子流程内部开始 / 结束节点不可删除')
        return false
      }
      if (model.isGroup) {
        warn('请使用内置子流程容器的整树删除操作')
        return false
      }
    }
    return rawDeleteNode(id)
  }
  lf.runScopeMutation = fn => {
    const previous = deletingMembers
    deletingMembers = true
    try { return fn() } finally { deletingMembers = previous }
  }

  function beginDrag() {
    checkpoint()
    dragSnapshot = configGraph()
  }

  function validateDrop(ids) {
    if (!dragSnapshot) return
    const models = graph.nodes
    let message = ''
    for (const id of ids) {
      const model = lf.getNodeModelById(id)
      if (!model || model.properties.attachedToNodeCode) continue
      const isDescendant = candidate => {
        let cursor = candidate
        const seen = new Set()
        while (cursor && !seen.has(cursor.id)) {
          if (cursor.id === id) return true
          seen.add(cursor.id)
          cursor = lf.getNodeModelById(cursor.properties.scopeNodeCode)
        }
        return false
      }
      const candidates = models.filter(container => container.isGroup && container.visible && container.id !== id
        && !isDescendant(container)
        && Math.abs(model.x - container.x) <= container.width / 2
        && Math.abs(model.y - container.y) <= container.height / 2)
      // 包含多层容器时取最内层；不依赖数组顺序和点击产生的 zIndex。
      const target = candidates.sort((a, b) => a.width * a.height - b.width * b.height)[0]
      const result = validateScopeDrop({ node: model, targetContainerId: target?.id })
      if (!result.allowed) { message = result.message; break }
    }
    if (message) {
      graph.graphDataToModel(dragSnapshot)
      warn(message)
    } else {
      // 磁吸属于同一次拖动，必须先完成几何调整再提交唯一的 drop 历史记录。
      alignDroppedNodes(ids)
    }
    dragSnapshot = null
    checkpoint()
  }

  // 角色切换不会触发 LogicFlow 的 resize；只推开同层挡住容器的节点，保留手工排版。
  function makeRoom(container) {
    const scope = container.properties.scopeNodeCode || ''
    const siblings = graph.nodes.filter(node => node !== container && !node.properties.attachedToNodeCode
      && (node.properties.scopeNodeCode || '') === scope)
    const queue = [container]
    const placed = new Set([container.id])
    for (const host of queue) {
      for (const node of siblings) {
        if (placed.has(node.id)) continue
        const dx = node.x - host.x
        const dy = node.y - host.y
        const gapX = (host.width + node.width) / 2 + 48 - Math.abs(dx)
        const gapY = (host.height + node.height) / 2 + 32 - Math.abs(dy)
        if (gapX <= 0 || gapY <= 0) continue
        const horizontal = gapX <= gapY
        graph.moveNode(node.id, horizontal ? (Math.sign(dx) || 1) * gapX : 0,
          horizontal ? 0 : (Math.sign(dy) || 1) * gapY, true)
        placed.add(node.id)
        queue.push(node)
      }
    }
  }

  lf.on('node:properties-change', ({ id, preProperties, properties }) => {
    if (rebuilding || preProperties?.nodeConfig === properties?.nodeConfig) return
    const model = lf.getNodeModelById(id)
    if (!model || model.type !== 'between' || !!readEmbeddedSubProcess({ properties: preProperties }) === model.isGroup) return
    if (model.isGroup) makeRoom(model)
    updateEdgePointByAnchors(model, graph)
  })
  lf.on('node:add,node:delete,node:properties-change', syncMembership)
  lf.on('node:dnd-add', ({ data }) => {
    const model = lf.getNodeModelById(data.id)
    if (!model) return
    const target = graph.nodes.filter(group => group.isGroup && group.visible && group.id !== model.id
      && Math.abs(model.x - group.x) <= group.width / 2 && Math.abs(model.y - group.y) <= group.height / 2)
      .sort((a, b) => a.width * a.height - b.width * b.height)[0]
    if (target?.isCollapsed) {
      rawDeleteNode(model.id)
      warn('折叠的内置子流程不能新增节点，请先展开')
      return
    }
    if (target) lf.setProperties(model.id, { scopeNodeCode: target.id })
    syncMembership()
  })
  lf.on('node:mousedown,selection:mousedown', beginDrag)
  lf.on('node:drop', ({ data }) => validateDrop([data.id]))
  lf.on('selection:drop', () => validateDrop(graph.getSelectElements().nodes.map(node => node.id)))
  lf.on('node:resize', ({ model }) => {
    if (model?.isGroup && !model.isCollapsed) {
      model.expandWidth = model.width
      model.expandHeight = model.height
      setConfig(updateSubProcessLayout(getConfig(), model.id, { width: model.width, height: model.height }))
    }
  })
  return { checkpoint, toggle, syncMembership, restoreCollapsed }
}
