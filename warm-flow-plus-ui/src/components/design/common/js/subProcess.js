/*
 * MIT License - warm-flow-plus designer subprocess graph helpers.
 */
export const MAX_EMBED_DEPTH = 3

/** 审批配置字段：中间节点转内置子流程时迁到内部审批节点，容器本身重置为默认值 */
export const APPROVAL_PROPERTY_KEYS = [
  'permissionFlag', 'nodeRatio', 'cooperateType', 'collaborativeWay', 'anyNodeSkip', 'formCustom', 'formPath'
]

/** 节点配置里的审批配置段：随角色转换在容器与内部审批节点之间迁移 */
export const APPROVAL_NODE_CONFIG_KEYS = ['copy', 'groupSign', 'reject']

/** 容器节点上的审批字段默认值（容器是占位节点，不承载办理配置） */
export const APPROVAL_PROPERTY_RESET = {
  collaborativeWay: '1',
  nodeRatio: '0',
  cooperateType: 'parallel',
  permissionFlag: '',
  anyNodeSkip: '',
  formCustom: '',
  formPath: ''
}

const CONTAINER_WIDTH = 360
const CONTAINER_HEIGHT = 220

function parseConfig(json) {
  if (!json) return {}
  if (typeof json === 'object') return JSON.parse(JSON.stringify(json))
  try {
    const parsed = JSON.parse(json)
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {}
  } catch (e) {
    return {}
  }
}

export function parseDefConfig(json) {
  return parseConfig(json)
}

/**
 * 合并 def_config，保留未知键（autoPass 等）；patch 中值为 undefined 表示删除该键。
 */
export function mergeDefConfig(existingJson, patch = {}) {
  const merged = { ...parseConfig(existingJson) }
  Object.keys(patch || {}).forEach((key) => {
    if (patch[key] === undefined) delete merged[key]
    else merged[key] = patch[key]
  })
  return JSON.stringify(merged)
}

export function getEmbeddedConfig(node) {
  // 定义节点把 nodeConfig 放顶层，LogicFlow 画布节点放在 properties 下
  const root = parseConfig(node?.properties?.nodeConfig ?? node?.nodeConfig)
  return root.embeddedSubProcess && typeof root.embeddedSubProcess === 'object' ? root.embeddedSubProcess : null
}

/** 节点是否为内置子流程容器（画布节点 / 定义节点均可用） */
export function isEmbeddedContainerNode(node) {
  return !!getEmbeddedConfig(node)
}

/**
 * 在画布节点中找出包住指定坐标的最内层内置子流程容器（按包围盒面积最小判定）。
 * 用于拖入新容器时确定落点所属作用域；显式传入 excludeId 可排除自身。
 */
export function findEnclosingContainer(nodes = [], point, excludeId = '') {
  const x = Number(point?.x)
  const y = Number(point?.y)
  if (!Number.isFinite(x) || !Number.isFinite(y)) return null
  const candidates = (nodes || []).filter(node => {
    if (!node || node.id === excludeId || !isEmbeddedContainerNode(node)) return false
    const width = Number(node.properties?.width ?? node.width)
    const height = Number(node.properties?.height ?? node.height)
    if (!(width > 0 && height > 0)) return false
    return Math.abs(x - node.x) <= width / 2 && Math.abs(y - node.y) <= height / 2
  })
  if (candidates.length === 0) return null
  const area = node => Number(node.properties?.width ?? node.width) * Number(node.properties?.height ?? node.height)
  return candidates.sort((a, b) => area(a) - area(b))[0]
}

/**
 * 把已存在的中间节点配置为内置子流程容器：校验嵌套深度与内部编码冲突，写入
 * embeddedSubProcess 配置（保留原有 variables / listener 等其他配置），并生成内部
 * 开始 → 审批 → 结束节点。调用方负责创建节点本身及后续布局刷新。
 *
 * @param {Object} lf LogicFlow 实例
 * @param {string} containerId 容器节点编码
 * @param {Object} [options] { scopeNodeCode, withApproval, approveName }
 * @returns {{ ok: boolean, message?: string, id?: string, scopeNodeCode?: string,
 *   startNodeCode?: string, endNodeCode?: string, approveNodeCode?: string }}
 */
export function configureEmbeddedContainer(lf, containerId, options = {}) {
  const model = lf?.getNodeModelById?.(containerId)
  if (!model) return { ok: false, message: '节点不存在' }
  if (model.type && model.type !== 'between') return { ok: false, message: '内置子流程只能配置在中间节点上' }
  if (getEmbeddedConfig(model)) return { ok: false, message: '节点已是内置子流程' }
  const graph = lf.getGraphData?.() || { nodes: [], edges: [] }
  const hasScopeOption = options.scopeNodeCode !== undefined && options.scopeNodeCode !== null
  const scope = hasScopeOption ? options.scopeNodeCode : (model.properties?.scopeNodeCode || '')
  if (scope) {
    if (scope === containerId) return { ok: false, message: '内置子流程容器不能自包含' }
    const parent = lf.getNodeModelById?.(scope)
    if (!parent || !getEmbeddedConfig(parent)) return { ok: false, message: '所属内置子流程不存在' }
    if (containerDepth(graph, scope) >= MAX_EMBED_DEPTH) return { ok: false, message: '最多支持 3 层嵌套' }
  }
  const startNodeCode = options.startNodeCode || `${containerId}_start`
  const endNodeCode = options.endNodeCode || `${containerId}_end`
  if ([startNodeCode, endNodeCode].some(code => code !== containerId && lf.getNodeModelById?.(code))) {
    return { ok: false, message: '内部开始或结束节点编码已被占用，请先调整节点编码' }
  }
  const nodeConfig = {
    ...parseConfig(model.properties?.nodeConfig),
    embeddedSubProcess: { startNodeCode, endNodeCode }
  }
  const patch = {
    nodeConfig: JSON.stringify(nodeConfig),
    width: CONTAINER_WIDTH,
    height: CONTAINER_HEIGHT
  }
  if (scope) patch.scopeNodeCode = scope
  lf.setProperties?.(containerId, patch)
  const embeddedModel = lf.getNodeModelById?.(containerId)
  if (embeddedModel) {
    embeddedModel.width = CONTAINER_WIDTH
    embeddedModel.height = CONTAINER_HEIGHT
  }
  const created = ensureEmbeddedInternalNodes(lf, containerId, startNodeCode, endNodeCode, {
    withApproval: options.withApproval !== false,
    approveName: options.approveName
  })
  return { ok: true, id: containerId, scopeNodeCode: scope, ...created }
}

/**
 * 拆出节点上的审批办理配置：properties 中的办理人 / 完成方式 / 驳回 / 表单字段，
 * 以及 nodeConfig 中的 copy / groupSign / reject 段；其余配置留在 restNodeConfig。
 */
export function extractApprovalConfig(properties = {}) {
  const source = properties && typeof properties === 'object' ? properties : {}
  const approvalProperties = {}
  APPROVAL_PROPERTY_KEYS.forEach(key => {
    if (source[key] !== undefined && source[key] !== null) approvalProperties[key] = source[key]
  })
  const restNodeConfig = parseConfig(source.nodeConfig)
  const approvalNodeConfig = {}
  APPROVAL_NODE_CONFIG_KEYS.forEach(key => {
    if (restNodeConfig[key] !== undefined && restNodeConfig[key] !== null) {
      approvalNodeConfig[key] = restNodeConfig[key]
      delete restNodeConfig[key]
    }
  })
  return { properties: approvalProperties, nodeConfig: approvalNodeConfig, restNodeConfig }
}

/** 合并 nodeConfig 段并序列化为画布上约定的 JSON 字符串；为空时返回空串 */
export function buildNodeConfigJson(nodeConfig, extra = {}) {
  const merged = { ...parseConfig(nodeConfig), ...(extra || {}) }
  return Object.keys(merged).length ? JSON.stringify(merged) : ''
}

export function buildScopeTree(nodes = []) {
  const byScope = new Map()
  nodes.forEach((node) => {
    const scope = node.scopeNodeCode || ''
    if (!byScope.has(scope)) byScope.set(scope, [])
    byScope.get(scope).push(node)
  })
  return byScope
}

export function embeddedDepth(nodes = [], containerCode) {
  const byCode = new Map(nodes.map((n) => [n.nodeCode, n]))
  let depth = containerCode ? 1 : 0
  let cursor = byCode.get(containerCode)
  const seen = new Set()
  while (cursor && cursor.scopeNodeCode) {
    if (seen.has(cursor.scopeNodeCode)) return Infinity
    seen.add(cursor.scopeNodeCode)
    depth++
    cursor = byCode.get(cursor.scopeNodeCode)
  }
  return depth
}

/**
 * 收集容器整棵子树（含嵌套容器内部节点）、内部连线与附着在子树节点上的边界事件。
 */
export function collectSubtree(definition, containerCode) {
  const nodes = definition?.nodeList || []
  const byScope = buildScopeTree(nodes)
  const nodeCodes = new Set()
  const queue = [containerCode]
  while (queue.length) {
    const scope = queue.shift()
    const members = byScope.get(scope) || []
    members.forEach((member) => {
      if (!nodeCodes.has(member.nodeCode)) {
        nodeCodes.add(member.nodeCode)
        queue.push(member.nodeCode)
      }
    })
  }
  const boundaryHosts = new Set([...nodeCodes, containerCode])
  const boundaryCodes = nodes
    .filter((n) => n.attachedToNodeCode && boundaryHosts.has(n.attachedToNodeCode))
    .map((n) => n.nodeCode)
  const allRemove = new Set([...nodeCodes, ...boundaryCodes])
  const edges = []
  nodes.forEach((n) => {
    (n.skipList || []).forEach((s) => {
      if (allRemove.has(s.nowNodeCode) || allRemove.has(s.nextNodeCode)) {
        edges.push({ nowNodeCode: s.nowNodeCode, nextNodeCode: s.nextNodeCode, skipType: s.skipType })
      }
    })
  })
  return {
    nodeCodes: [...allRemove],
    innerNodeCodes: [...nodeCodes],
    boundaryCodes,
    edges
  }
}

/**
 * 纯函数校验子流程定义：嵌入深度、成员树、跨作用域连线。
 */
export function validateSubProcessDefinition(definition) {
  const errors = []
  const nodes = definition?.nodeList || []
  const byCode = new Map(nodes.map((n) => [n.nodeCode, n]))
  for (const node of nodes) {
    const config = parseConfig(node?.nodeConfig)
    if (config.callActivity !== undefined) {
      errors.push(`[${node.nodeCode}]外置子流程功能已移除，请删除 callActivity 配置`)
    }
    const embedded = getEmbeddedConfig(node)
    if (embedded) {
      const depth = embeddedDepth(nodes, node.nodeCode)
      if (depth > MAX_EMBED_DEPTH) errors.push(`[${node.nodeCode}]内置子流程嵌套深度超过 3 层`)
    }
    if (node.scopeNodeCode) {
      const container = byCode.get(node.scopeNodeCode)
      if (!container || !getEmbeddedConfig(container)) {
        errors.push(`[${node.nodeCode}]scopeNodeCode 指向的容器不存在`)
      }
      if (node.scopeNodeCode === node.nodeCode) errors.push(`[${node.nodeCode}]容器不能自包含`)
    }
    for (const skip of node.skipList || []) {
      const target = byCode.get(skip.nextNodeCode)
      if (!target) continue
      if ((node.scopeNodeCode || '') !== (target.scopeNodeCode || '')) {
        errors.push(`[${node.nodeCode}->${skip.nextNodeCode}]不支持跨子流程作用域连线`)
      }
    }
  }
  return errors
}

/**
 * 为内置子流程容器生成内部开始 / 结束节点（可选附带默认内部审批节点），
 * 直接写入 LogicFlow 画布数据。已存在的节点编码不会重复创建。
 *
 * @param {Object} lf LogicFlow 实例
 * @param {string} containerCode 容器节点编码
 * @param {string} startCode 内部开始节点编码
 * @param {string} endCode 内部结束节点编码
 * @param {Object} [options] { withApproval, approveName }
 * @returns {{ startNodeCode: string, endNodeCode: string, approveNodeCode?: string }}
 */
export function ensureEmbeddedInternalNodes(lf, containerCode, startCode, endCode, options = {}) {
  const hasNode = code => !!lf?.getNodeModelById?.(code)
  const nodeModel = lf?.getNodeModelById?.(containerCode)
  const baseX = Number(nodeModel?.x ?? 400)
  const baseY = Number(nodeModel?.y ?? 300)
  const add = (code, type, x, y, name) => {
    if (hasNode(code)) return
    lf.addNode({
      type,
      id: code,
      x,
      y,
      text: { value: name, x, y },
      properties: {
        name,
        nodeName: name,
        scopeNodeCode: containerCode,
        ...(type === 'between' ? { collaborativeWay: '1', nodeRatio: '0', cooperateType: 'parallel' } : {})
      }
    })
  }
  const addEdge = (sourceId, targetId) => {
    if (!lf?.getEdgeModelById) return
    lf.addEdge({ type: 'skip', sourceNodeId: sourceId, targetNodeId: targetId })
  }
  const offset = options.withApproval ? 128 : 90
  add(startCode, 'start', baseX - offset, baseY, '内部开始')
  let approveNodeCode
  if (options.withApproval) {
    const base = `${containerCode}_approve`
    approveNodeCode = base
    let suffix = 1
    while (hasNode(approveNodeCode)) {
      const existing = lf.getNodeModelById(approveNodeCode)
      if (existing.type === 'between' && existing.properties?.scopeNodeCode === containerCode) break
      approveNodeCode = `${base}_${suffix++}`
    }
    add(approveNodeCode, 'between', baseX, baseY, options.approveName || '子流程审批')
    add(endCode, 'end', baseX + offset, baseY, '内部结束')
    addEdge(startCode, approveNodeCode)
    addEdge(approveNodeCode, endCode)
  } else {
    add(endCode, 'end', baseX + offset, baseY, '内部结束')
    addEdge(startCode, endCode)
  }
  return { startNodeCode: startCode, endNodeCode: endCode, ...(approveNodeCode ? { approveNodeCode } : {}) }
}

/**
 * 解散内置容器：移除其作用域下全部后代节点、内部连线与附着在子树上的边界事件。
 *
 * @param {Object} lf LogicFlow 实例
 * @param {string} containerCode 容器节点编码
 * @returns {Array<string>} 被移除的节点编码
 */
export function removeEmbeddedSubtree(lf, containerCode) {
  if (!lf?.getGraphData || !containerCode) return []
  const graph = lf.getGraphData()
  const definition = {
    nodeList: (graph.nodes || []).map(node => ({
      nodeCode: node.id,
      scopeNodeCode: node.properties?.scopeNodeCode,
      attachedToNodeCode: node.properties?.attachedToNodeCode,
      nodeConfig: node.properties?.nodeConfig,
      skipList: (graph.edges || [])
        .filter(edge => edge.sourceNodeId === node.id)
        .map(edge => ({ nowNodeCode: edge.sourceNodeId, nextNodeCode: edge.targetNodeId, skipType: edge.properties?.skipType }))
    }))
  }
  const subtree = collectSubtree(definition, containerCode)
  const remove = () => {
    const removed = []
    subtree.edges.forEach(edge => {
      const graphEdge = (graph.edges || []).find(e => e.sourceNodeId === edge.nowNodeCode && e.targetNodeId === edge.nextNodeCode)
      if (graphEdge) lf.deleteEdge(graphEdge.id)
    })
    subtree.nodeCodes.forEach(code => {
      if (code === containerCode) return
      if (lf.getNodeModelById?.(code)) {
        lf.deleteNode(code)
        removed.push(code)
      }
    })
    return removed
  }
  // 显式的角色切换允许整树清理；普通 Delete 路径仍禁止删除内部开始 / 结束。
  return lf.runScopeMutation ? lf.runScopeMutation(remove) : remove()
}

/**
 * 收集内置容器整棵作用域子树（含多层嵌套成员与递归附着的边界事件）的节点编码。
 * 用于仿钉钉 / 经典模式整树删除时同步清除折叠隐藏成员、内部边与边界事件分支。
 *
 * @param {Object} graph { nodes, edges }
 * @param {string} containerCode 容器节点编码
 * @returns {{ selfCode: string, memberCodes: string[], boundaryCodes: string[], allCodes: string[] }}
 */
export function collectContainerTree(graph, containerCode) {
  const nodes = graph?.nodes || []
  const memberSet = new Set()
  const scopeQueue = [containerCode]
  const visitedScopes = new Set()
  while (scopeQueue.length) {
    const scope = scopeQueue.shift()
    if (visitedScopes.has(scope)) continue
    visitedScopes.add(scope)
    nodes.forEach(node => {
      const nodeScope = node.properties?.scopeNodeCode ?? node.scopeNodeCode ?? null
      if (nodeScope === scope && node.id !== containerCode && !memberSet.has(node.id)) {
        memberSet.add(node.id)
        scopeQueue.push(node.id)
      }
    })
  }
  const boundarySet = new Set()
  let grew = true
  while (grew) {
    grew = false
    nodes.forEach(node => {
      const attached = node.properties?.attachedToNodeCode || node.attachedToNodeCode
      if (!attached || memberSet.has(node.id) || boundarySet.has(node.id)) return
      if (attached === containerCode || memberSet.has(attached) || boundarySet.has(attached)) {
        boundarySet.add(node.id)
        grew = true
      }
    })
  }
  return {
    selfCode: containerCode,
    memberCodes: [...memberSet],
    boundaryCodes: [...boundarySet],
    allCodes: [containerCode, ...memberSet, ...boundarySet]
  }
}

/**
 * 从全量图中整树移除内置容器节点、全部后代节点、附着边界事件以及涉及这些节点的连线。
 * 返回新的 graph 对象（不修改入参）。
 *
 * @param {Object} graph { nodes, edges }
 * @param {string} containerCode 容器节点编码
 * @returns {{ nodes: Array, edges: Array, removedCodes: string[] }}
 */
export function removeContainerTreeFromGraph(graph, containerCode) {
  const tree = collectContainerTree(graph, containerCode)
  const removeSet = new Set(tree.allCodes)
  const nodes = (graph?.nodes || []).filter(node => !removeSet.has(node.id))
  const edges = (graph?.edges || []).filter(edge => !removeSet.has(edge.sourceNodeId) && !removeSet.has(edge.targetNodeId))
  return { nodes, edges, removedCodes: tree.allCodes }
}

/**
 * 计算给定容器节点的嵌套深度（根流程容器为 1，超过 3 层非法）。
 */
export function containerDepth(graph, containerCode) {
  const nodes = graph?.nodes || []
  const byId = new Map(nodes.map(node => [node.id, node]))
  let depth = 1
  let cursor = byId.get(containerCode)
  const seen = new Set()
  while (cursor && !seen.has(cursor.id)) {
    seen.add(cursor.id)
    const scope = cursor.properties?.scopeNodeCode || cursor.scopeNodeCode
    if (!scope) break
    depth++
    cursor = byId.get(scope)
  }
  return depth
}
