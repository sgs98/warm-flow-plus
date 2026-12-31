/**
 * 设计器模式转换的坐标重排工具。
 *
 * 经典(CLASSICS) → 仿钉钉(MIMIC) 需要把自由布局重排为上下结构：
 * - y 按拓扑分层（最长路径），层高 LAYER_HEIGHT；
 * - x 先取「双亲均值」（汇聚节点自然回到中轴），再按层以均值为中心、
 *   MIN_GAP 间距展开消解碰撞；
 * - 同时补齐 properties.width/height（仿钉钉边线路由依赖这些尺寸）。
 *
 * 仿钉钉 → 经典 不需要重排（经典是自由布局，竖排坐标可直接用）。
 *
 * @author warm
 * @since 2026/9/26
 */
import {isGateWay, isLabelOnNode} from './tool.js'
import { computeLayeredLayout } from './autoLayout.js'

const LAYER_HEIGHT = 140
const MIN_GAP = 300
const CENTER_X = 700
const TOP_Y = 100
// 经典网关的标签画在菱形下方（与 tool.js 旧数据回退约定一致）
const GATEWAY_LABEL_OFFSET = 40
const BOUNDARY_EVENT_TYPES = new Set(['TIMER_BOUNDARY', 'MESSAGE_BOUNDARY', 'ERROR_BOUNDARY'])

function isBoundaryEventNode(node) {
  const eventType = node?.properties?.eventType
  return typeof eventType === 'string' && BOUNDARY_EVENT_TYPES.has(eventType)
}

function resolveBoundaryHost(node, nodes, nodeById) {
  const attached = node?.properties?.attachedToNodeCode
  if (!attached) return null
  if (nodeById.has(attached)) return attached
  const match = nodes.find(item => item.id === attached || item.properties?.nodeCode === attached)
  return match ? match.id : null
}

// 仿钉钉各节点类型的尺寸（边线路由与锚点计算依赖）
const MIMIC_SIZE = {
  start: { width: 76, height: 40 },
  end: { width: 76, height: 40 },
  between: { width: 260, height: 76 },
  service: { width: 260, height: 76 },
  serial: { width: 36, height: 36 },
  parallel: { width: 36, height: 36 },
  inclusive: { width: 36, height: 36 }
}

/**
 * 将节点/连线重排为仿钉钉上下结构布局。
 *
 * @param {Array} nodes LogicFlow 节点数组（原地修改 x/y/text/properties）
 * @param {Array} edges LogicFlow 连线数组（用于拓扑分层，不修改）
 * @returns {boolean} 是否成功重排（找不到开始节点时返回 false）
 */
export const relayoutToMimic = (nodes, edges, sizeOverrides = null) => {
  if (!nodes || nodes.length === 0) {
    return false
  }
  const nodeById = new Map(nodes.map(node => [node.id, node]))
  const start = nodes.find(node => node.type === 'start')
  if (!start) {
    return false
  }
  // 同层兄弟节点的左右顺序沿用原始 x，避免多轮重排后分支左右互换。
  const originalX = new Map(nodes.map(node => [node.id, Number(node.x) || 0]))
  const sizeOf = node => sizeOverrides?.get?.(node.id) || MIMIC_SIZE[node.type]
  const heightOf = node => Math.max(76, Number(sizeOf(node)?.height) || 76)
  const gapForRow = row => sizeOverrides
    ? Math.max(MIN_GAP, ...row.map(node => (Number(sizeOf(node)?.width) || 260) + 40))
    : MIN_GAP

  // 先识别回退边（REJECT 退回线等），避免回边把主干节点逐层顶下去。
  // 与 autoLayout 的分层口径保持一致：DFS 栈上的目标即为回边，不参与分层与双亲均值。
  const isRejectEdge = edge => edge.skipType === 'REJECT' || edge.properties?.skipType === 'REJECT'
  const layoutEdges = edges.filter(edge => nodeById.has(edge.sourceNodeId)
    && nodeById.has(edge.targetNodeId) && !isRejectEdge(edge))
  const allChildren = new Map(nodes.map(node => [node.id, []]))
  layoutEdges.forEach(edge => {
    allChildren.get(edge.sourceNodeId).push(edge.targetNodeId)
  })
  const state = new Map(nodes.map(node => [node.id, 0]))
  const backEdgeKeys = new Set()
  const visit = rootId => {
    const stack = [{ id: rootId, index: 0 }]
    state.set(rootId, 1)
    while (stack.length > 0) {
      const frame = stack[stack.length - 1]
      const kids = allChildren.get(frame.id) || []
      if (frame.index >= kids.length) {
        state.set(frame.id, 2)
        stack.pop()
        continue
      }
      const childId = kids[frame.index++]
      const childState = state.get(childId)
      if (childState === 1) {
        backEdgeKeys.add(`${frame.id}\u0000${childId}`)
      } else if (childState === 0) {
        state.set(childId, 1)
        stack.push({ id: childId, index: 0 })
      }
    }
  }
  ;[start.id, ...nodes.map(node => node.id)].forEach(nodeId => {
    if (state.get(nodeId) === 0) {
      visit(nodeId)
    }
  })

  // 前向边邻接表
  const parents = new Map(nodes.map(node => [node.id, []]))
  const children = new Map(nodes.map(node => [node.id, []]))
  layoutEdges.forEach(edge => {
    if (!backEdgeKeys.has(`${edge.sourceNodeId}\u0000${edge.targetNodeId}`)) {
      parents.get(edge.targetNodeId).push(edge.sourceNodeId)
      children.get(edge.sourceNodeId).push(edge.targetNodeId)
    }
  })

  // 边界事件通过 attachedToNodeCode 附着在宿主任务上，没有显式入口连线；
  // 拓扑分层时补一条宿主 → 边界的隐式关系，再把边界分支整体上提一层，
  // 使边界事件与宿主任务同层、处理分支接在其下方，而不是和开始节点叠在顶层。
  const boundaryHosts = new Map()
  nodes.forEach(node => {
    if (!isBoundaryEventNode(node)) return
    const hostId = resolveBoundaryHost(node, nodes, nodeById)
    if (hostId && hostId !== node.id) boundaryHosts.set(node.id, hostId)
  })
  const layerChildren = new Map(nodes.map(node => [node.id, [...children.get(node.id)]]))
  boundaryHosts.forEach((hostId, boundaryId) => {
    const list = layerChildren.get(hostId)
    if (list && !list.includes(boundaryId)) list.push(boundaryId)
  })

  // 1) 拓扑分层：y = 最长路径层数 × 层高（防环：只允许沿未定层节点前进）
  const layer = new Map()
  const maxLayer = nodes.length
  const queue = [start.id]
  layer.set(start.id, 0)
  while (queue.length > 0) {
    const current = queue.shift()
    const nextLayer = layer.get(current) + 1
    layerChildren.get(current).forEach(childId => {
      if (!layer.has(childId)) {
        layer.set(childId, nextLayer)
        queue.push(childId)
      } else if (layer.get(childId) < nextLayer && nextLayer <= maxLayer) {
        // 汇聚回边取最长路径；异常环路受 maxLayer 限制，避免转换无限循环。
        layer.set(childId, nextLayer)
        queue.push(childId)
      }
    })
  }
  const boundaryBranchNodes = new Set()
  boundaryHosts.forEach((_, boundaryId) => {
    const pending = [boundaryId]
    while (pending.length > 0) {
      const id = pending.pop()
      if (boundaryBranchNodes.has(id)) continue
      boundaryBranchNodes.add(id)
      ;(children.get(id) || []).forEach(childId => pending.push(childId))
    }
  })
  boundaryBranchNodes.forEach(id => {
    if (layer.has(id)) {
      layer.set(id, Math.max(0, layer.get(id) - 1))
    }
  })

  // 2) 拓扑序（按层升序、同层稳定）：先算主链节点 x（取双亲均值），
  //    边界事件放到所在层最右侧，处理分支再沿自己的父节点向下排布。
  const ordered = [...nodes].sort((a, b) => (layer.get(a.id) ?? 0) - (layer.get(b.id) ?? 0))
  const byLayer = new Map()
  ordered.forEach(node => {
    const key = layer.get(node.id) ?? 0
    if (!byLayer.has(key)) {
      byLayer.set(key, [])
    }
    byLayer.get(key).push(node)
  })
  const layerKeys = [...byLayer.keys()].sort((a, b) => a - b)
  const layerY = new Map()
  if (!sizeOverrides) {
    layerKeys.forEach((key, index) => layerY.set(key, TOP_Y + index * LAYER_HEIGHT))
  } else {
    let cursorY = TOP_Y
    layerKeys.forEach((key, index) => {
      const height = Math.max(...byLayer.get(key).map(heightOf))
      const nextHeight = index + 1 < layerKeys.length
        ? Math.max(...byLayer.get(layerKeys[index + 1]).map(heightOf)) : 76
      layerY.set(key, cursorY)
      cursorY += height / 2 + (LAYER_HEIGHT - 76) + nextHeight / 2
    })
  }
  layerKeys.forEach(key => {
    const row = byLayer.get(key)
    const normalRow = row.filter(node => !boundaryHosts.has(node.id))
    const boundaryRow = row.filter(node => boundaryHosts.has(node.id))
    normalRow.forEach(node => {
      const parentIds = parents.get(node.id)
      if (!parentIds || parentIds.length === 0) {
        node.x = node === start ? CENTER_X : (node.x ?? CENTER_X)
      } else {
        const parentXs = parentIds.map(id => nodeById.get(id).x).filter(x => x !== undefined)
        node.x = parentXs.length > 0
          ? parentXs.reduce((sum, x) => sum + x, 0) / parentXs.length
          : CENTER_X
      }
      node.y = layerY.get(key)
    })

    // 3) 逐层消解碰撞：保持该层均值不动，以固定/自适应间距均匀展开
    if (normalRow.length > 1) {
      normalRow.sort((a, b) => (originalX.get(a.id) - originalX.get(b.id)) || (a.x - b.x))
      const mean = normalRow.reduce((sum, node) => sum + node.x, 0) / normalRow.length
      normalRow.forEach((node, index) => {
        node.x = mean + (index - (normalRow.length - 1) / 2) * gapForRow(normalRow)
      })
    }

    let rightMost = normalRow.length
      ? Math.max(...normalRow.map(node => node.x))
      : CENTER_X
    boundaryRow.sort((a, b) => (originalX.get(a.id) - originalX.get(b.id)) || String(a.id).localeCompare(String(b.id)))
    boundaryRow.forEach(node => {
      rightMost += gapForRow(row)
      node.x = rightMost
      node.y = layerY.get(key)
    })
  })

  // 4) 文本坐标与仿钉钉尺寸补齐
  ordered.forEach(node => {
    if (node.text) {
      node.text.x = node.x
      node.text.y = node.y
    }
    const size = sizeOf(node)
    if (size) {
      // LogicFlow 会同时读取节点自身尺寸和 properties 尺寸；转换时两处必须保持一致，
      // 否则保存后重新加载可能按旧尺寸计算文本与边线锚点。
      node.width = size.width
      node.height = size.height
      node.properties = node.properties || {}
      node.properties.width = size.width
      node.properties.height = size.height
    }
  })
  return true
}

/**
 * 把仿钉钉节点数据归一到经典模式：清尺寸 + 回正网关标签。
 *
 * 尺寸：经典模式的节点尺寸本该由注册元素（矩形 / 菱形 / 圆形）决定，但 RectNodeModel.setAttributes
 * 会把 properties.width/height 重新应用回节点尺寸；「仿钉钉 → 经典」若不清理，
 * 审批卡会保持仿钉钉的 260x76，与经典默认的 100x80 不一致。
 *
 * 标签：仿钉钉把节点文本放在节点中心，转回经典后网关标签会压住菱形（经典网关标签约定在
 * 菱形下方 40px）；经典模式标签不可拖拽，回正不会覆盖用户意图。
 *
 * @param {Array} nodes LogicFlow 节点数组（原地修改）
 */
export const normalizeClassicNodes = nodes => {
  if (!nodes || nodes.length === 0) {
    return
  }
  nodes.forEach(node => {
    // 内置子流程容器保留展开尺寸（由 def_config.subProcessLayouts / 布局计算写入）
    let embedded = false
    try {
      const raw = node.properties?.nodeConfig
      const parsed = typeof raw === 'object' ? raw : JSON.parse(raw || '{}')
      embedded = !!(parsed && parsed.embeddedSubProcess && typeof parsed.embeddedSubProcess === 'object')
    } catch (e) {
      embedded = false
    }
    if (embedded) {
      const width = Number(node.properties?.width ?? node.width)
      const height = Number(node.properties?.height ?? node.height)
      node.width = Number.isFinite(width) && width > 0 ? width : 360
      node.height = Number.isFinite(height) && height > 0 ? height : 220
      node.properties = node.properties || {}
      node.properties.width = node.width
      node.properties.height = node.height
    } else {
      delete node.width
      delete node.height
      if (node.properties) {
        delete node.properties.width
        delete node.properties.height
      }
    }
    if (isGateWay(node.type) && node.text && node.text.value) {
      node.text.x = node.x
      node.text.y = node.y + GATEWAY_LABEL_OFFSET
    }
  })
}

/**
 * 重置画布历史，把转换后的画布状态作为新的撤销基准。
 *
 * 模式转换会通过 updateEdges 删除并重建全部连线，这些中间状态会被 LogicFlow 记进历史；
 * 转换后按「上一步」会退回「节点已是新模型、连线还是旧模型路由」的错乱状态。
 * 这里在转换完成后重建基准：转换本身不可撤销，之后的编辑仍可正常撤销与重做。
 *
 * @param {Object} lf LogicFlow 实例
 */
export const resetHistory = lf => {
  const history = lf?.history
  if (!history || typeof history.destroy !== 'function' || typeof history.watch !== 'function') {
    return
  }
  // destroy 清空 undos/redos/curData 并停掉旧观察器，watch 以当前画布重新建立基准
  history.destroy()
  history.watch(lf.graphModel)
}

/**
 * 校正连线标签坐标（设计器不允许拖拽标签，坐标一律由连线几何算出，重置不会丢失用户意图）。
 *
 * @param {Object} lf LogicFlow 实例
 * @param {boolean} force true=按当前连线几何全部重算（布局转换后旧坐标已属于上一个布局）；
 *                        false=只修正压在节点上的标签，避免标签文字与节点文字叠加
 */
export const resetEdgeTextPositions = (lf, force = false) => {
  if (!lf || !lf.graphModel) {
    return
  }
  const nodeBoxes = lf.graphModel.nodes.map(node => ({
    x: node.x,
    y: node.y,
    width: node.width,
    height: node.height
  }))
  lf.graphModel.edges.forEach(edge => {
    const text = edge.text
    if (!text || !text.value || !Number.isFinite(text.x) || !Number.isFinite(text.y)) {
      return
    }
    if (force || isLabelOnNode(text, nodeBoxes)) {
      edge.resetTextPosition()
    }
  })
}

/**
 * 丢弃连线上保存的旧折点（坐标重排后旧折点不再贴合新位置），
 * 仿钉钉模式下由 updateEdges 按新坐标重建边路径。
 *
 * @param {Array} edges LogicFlow 连线数组（原地修改）
 */
export const clearEdgePoints = edges => {
  edges.forEach(edge => {
    delete edge.pointsList
    delete edge.startPoint
    delete edge.endPoint
  })
}

function parseScopeConfig(node) {
  const raw = node?.properties?.nodeConfig ?? node?.nodeConfig
  if (!raw) return {}
  if (typeof raw === 'object') return raw
  try {
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {}
  } catch (e) {
    return {}
  }
}

const scopeOfNode = node => node?.properties?.scopeNodeCode || node?.scopeNodeCode || ''

/** 内层先排版，父层按实际包围盒留位，最后统一换算为主画布坐标。 */
export function layoutMimicContainers({ nodes, edges }, collapsed = new Set()) {
  const buckets = new Map()
  const sizes = new Map()
  const offsets = new Map()
  const hidden = new Set()
  const byId = new Map(nodes.map(node => [node.id, node]))
  for (const node of nodes) {
    const scope = scopeOfNode(node)
    if (!buckets.has(scope)) buckets.set(scope, { nodes: [], edges: [] })
    buckets.get(scope).nodes.push(node)
  }
  for (const edge of edges) {
    const scope = scopeOfNode(byId.get(edge.sourceNodeId))
    if (scope === scopeOfNode(byId.get(edge.targetNodeId))) buckets.get(scope)?.edges.push(edge)
  }

  function measure(scope, depth, hide) {
    const group = buckets.get(scope)
    if (!group) return
    for (const node of group.nodes) {
      if (hide) hidden.add(node.id)
      if (!parseScopeConfig(node).embeddedSubProcess) {
        node.zIndex = 1
        continue
      }
      const folded = collapsed.has(node.id)
      node.properties._collapsed = folded
      // 容器必须在内部连线和卡片下方，点击容器也不能将它置顶。
      node.zIndex = -10 + depth
      measure(node.id, depth + 1, hide || folded)
      if (folded) sizes.delete(node.id)
    }
    // 未完成的导入图可能缺开始节点，保留位置，并给包围盒提供有效尺寸。
    if (!relayoutToMimic(group.nodes, group.edges, sizes)) {
      for (const node of group.nodes) {
        const size = sizes.get(node.id) || MIMIC_SIZE[node.type] || MIMIC_SIZE.between
        node.x = Number(node.x) || CENTER_X
        node.y = Number(node.y) || TOP_Y
        Object.assign(node, size)
        Object.assign(node.properties, size)
      }
    }
    if (!scope) return
    const left = Math.min(...group.nodes.map(n => n.x - n.width / 2))
    const right = Math.max(...group.nodes.map(n => n.x + n.width / 2))
    const top = Math.min(...group.nodes.map(n => n.y - n.height / 2))
    const bottom = Math.max(...group.nodes.map(n => n.y + n.height / 2))
    const returns = group.edges.filter(e => (e.properties?.skipType || e.skipType) === 'REJECT').length
    const padding = returns ? 40 + returns * 24 : 28
    sizes.set(scope, { width: Math.max(320, right - left + padding * 2), height: bottom - top + 120 })
    offsets.set(scope, { x: (left + right) / 2, y: (top + bottom) / 2 - 32 })
  }
  function place(scope, dx, dy) {
    for (const node of buckets.get(scope)?.nodes || []) {
      node.x += dx
      node.y += dy
      if (node.text) Object.assign(node.text, { x: node.x, y: node.y })
      const offset = offsets.get(node.id)
      if (offset) place(node.id, node.x - offset.x, node.y - offset.y)
    }
  }
  measure('', 0, false)
  place('', 0, 0)
  clearEdgePoints(edges)
  return hidden
}

const CONTAINER_PADDING = 32
// 容器顶部要容纳标题（顶边 +24）与副标题（顶边 +46），内部节点至少让出 64px，避免压在标题上
const CONTAINER_HEADER_PADDING = 64
const CONTAINER_MIN_WIDTH = 360
const CONTAINER_MIN_HEIGHT = 220
const DEFAULT_NODE_SIZE = { width: 100, height: 80 }

const nodeSizeOf = (node, layoutSizes) => {
  const computed = layoutSizes[node.id]
  if (computed) return computed
  const width = Number(node.width ?? node.properties?.width)
  const height = Number(node.height ?? node.properties?.height)
  return {
    width: Number.isFinite(width) && width > 0 ? width : DEFAULT_NODE_SIZE.width,
    height: Number.isFinite(height) && height > 0 ? height : DEFAULT_NODE_SIZE.height
  }
}

/**
 * 把全量图按作用域自底向上重排为经典模式（左 → 右横排）坐标：
 * 先算出最内层子图包围盒，撑开父容器宽高并把内部节点平移到父容器矩形内部，
 * 再把容器当作大尺寸节点参与外层横排；每一层内部节点坐标都绝对化到同一画布坐标系。
 * 每层坐标仅属于其所属画布视图，容器展开尺寸由返回的 layouts 记录（可写入 def_config）。
 *
 * @param {Array} nodes LogicFlow 节点 json（原地修改 x/y/width/height/properties）
 * @param {Array} edges LogicFlow 连线 json
 * @returns {{ layouts: Object<string, {width:number,height:number}> }}
 */
export const relayoutToClassicScoped = (nodes, edges) => {
  const layouts = {}
  if (!nodes || nodes.length === 0) return { layouts }
  const allEdges = edges || []
  const byScope = new Map()
  nodes.forEach(node => {
    const scope = scopeOfNode(node)
    if (!byScope.has(scope)) byScope.set(scope, [])
    byScope.get(scope).push(node)
  })
  const containerNodes = new Map()
  nodes.forEach(node => {
    const config = parseScopeConfig(node)
    if (config.embeddedSubProcess && typeof config.embeddedSubProcess === 'object') {
      containerNodes.set(node.id, node)
    }
  })

  // 容器深度（顶层容器深度 1）
  const depthOf = containerId => {
    let depth = 0
    let cursor = containerNodes.get(containerId)
    const seen = new Set()
    while (cursor && !seen.has(cursor.id)) {
      seen.add(cursor.id)
      depth++
      const parent = scopeOfNode(cursor)
      cursor = parent ? containerNodes.get(parent) : null
    }
    return depth
  }
  const containerIds = [...containerNodes.keys()].sort((a, b) => depthOf(b) - depthOf(a))

  // 每个容器的内部相对坐标（相对于容器左上角）
  const localPositions = new Map()
  containerIds.forEach(containerId => {
    const members = (byScope.get(containerId) || []).filter(node => node.id !== containerId)
    if (members.length === 0) {
      layouts[containerId] = { width: CONTAINER_MIN_WIDTH, height: CONTAINER_MIN_HEIGHT }
      localPositions.set(containerId, new Map())
      return
    }
    const codes = new Set(members.map(node => node.id))
    const memberEdges = allEdges.filter(edge => codes.has(edge.sourceNodeId) && codes.has(edge.targetNodeId))
    const layoutInput = members.map(node => {
      const size = nodeSizeOf(node, layouts)
      return { id: node.id, type: node.type, x: node.x, y: node.y, width: size.width, height: size.height }
    })
    const positions = computeLayeredLayout(layoutInput, memberEdges)
    let minLeft = Infinity
    let minTop = Infinity
    let maxRight = -Infinity
    let maxBottom = -Infinity
    positions.forEach(position => {
      const size = nodeSizeOf({ id: position.id }, layouts)
      minLeft = Math.min(minLeft, position.x - size.width / 2)
      maxRight = Math.max(maxRight, position.x + size.width / 2)
      minTop = Math.min(minTop, position.y - size.height / 2)
      maxBottom = Math.max(maxBottom, position.y + size.height / 2)
    })
    const contentWidth = maxRight - minLeft + CONTAINER_PADDING * 2
    const contentHeight = maxBottom - minTop + CONTAINER_HEADER_PADDING + CONTAINER_PADDING
    layouts[containerId] = {
      width: Math.max(CONTAINER_MIN_WIDTH, Math.round(contentWidth)),
      height: Math.max(CONTAINER_MIN_HEIGHT, Math.round(contentHeight))
    }
    // 水平方向最小尺寸带来的额外空间均分到两侧；垂直方向先给标题让出 padding，
    // 剩余额外空间再上下均分，保证内部节点不会顶到容器标题 / 副标题。
    const extraY = layouts[containerId].height - (maxBottom - minTop)
      - CONTAINER_HEADER_PADDING - CONTAINER_PADDING
    const shiftX = (layouts[containerId].width - minLeft - maxRight) / 2
    const shiftY = CONTAINER_HEADER_PADDING + Math.max(0, extraY) / 2 - minTop
    const local = new Map()
    positions.forEach(position => {
      local.set(position.id, { x: position.x + shiftX, y: position.y + shiftY })
    })
    localPositions.set(containerId, local)
  })

  // 根作用域布局：容器按已算出的展开尺寸参与横排
  const rootNodes = byScope.get('') || []
  const rootCodes = new Set(rootNodes.map(node => node.id))
  const rootEdges = allEdges.filter(edge => rootCodes.has(edge.sourceNodeId) && rootCodes.has(edge.targetNodeId))
  const rootInput = rootNodes.map(node => {
    const size = nodeSizeOf(node, layouts)
    return { id: node.id, type: node.type, x: node.x, y: node.y, width: size.width, height: size.height }
  })
  const rootPositions = computeLayeredLayout(rootInput, rootEdges)
  const nodeById = new Map(nodes.map(node => [node.id, node]))

  const placeScope = (scopeCode, absolutePositions) => {
    absolutePositions.forEach((position, id) => {
      const node = nodeById.get(id)
      if (!node) return
      node.x = Math.round(position.x)
      node.y = Math.round(position.y)
      if (node.text && typeof node.text === 'object') {
        node.text.x = node.x
        if (containerNodes.has(id)) {
          const size = layouts[id] || { width: CONTAINER_MIN_WIDTH, height: CONTAINER_MIN_HEIGHT }
          node.text.y = Math.round(node.y - size.height / 2 + 24)
        } else {
          node.text.y = node.y + (isGateWay(node.type) ? GATEWAY_LABEL_OFFSET : 0)
        }
      }
    })
    ;(byScope.get(scopeCode) || []).forEach(node => {
      if (!containerNodes.has(node.id)) return
      const size = layouts[node.id] || { width: CONTAINER_MIN_WIDTH, height: CONTAINER_MIN_HEIGHT }
      const left = node.x - size.width / 2
      const top = node.y - size.height / 2
      node.width = size.width
      node.height = size.height
      node.properties = node.properties || {}
      node.properties.width = size.width
      node.properties.height = size.height
      const local = localPositions.get(node.id) || new Map()
      const childAbsolute = new Map()
      ;(byScope.get(node.id) || []).forEach(member => {
        const localPos = local.get(member.id)
        if (localPos) childAbsolute.set(member.id, { x: left + localPos.x, y: top + localPos.y })
      })
      placeScope(node.id, childAbsolute)
    })
  }

  const rootPositionMap = new Map(rootPositions.map(position => [position.id, { x: position.x, y: position.y }]))
  placeScope('', rootPositionMap)

  // 兜底：没有布局到坐标的节点（游离子节点或异常作用域）保留原坐标
  nodes.forEach(node => {
    if (!Number.isFinite(node.x) || !Number.isFinite(node.y)) {
      node.x = 0
      node.y = 0
    }
  })
  return { layouts }
}
