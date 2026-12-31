/**
 * 保存前流程图检查
 *
 * 规则与后端发布校验「结构部分」（`FlowConfigUtil.validateGraph` +
 * `DefServiceImpl.checkFlowLegal`）对齐：目的不是替代后端校验，而是在点保存时就把
 * 必然导致「发布失败 / 流程跑不下去」的结构问题指出来，避免用户画完、发布时才发现。
 *
 * 只实现**从画布数据（nodes + edges）即可判定**的结构规则；事件节点的字段级校验
 * （事件类型合法性、定时参数、启动 / 结束事件拓扑）依赖后端 `EventType` 语义，
 * 由属性面板自身的 rules 与后端校验负责，这里不重复实现，避免两处漂移。
 *
 * 内置子流程按 `properties.scopeNodeCode` 分作用域校验：每个作用域（根流程 / 每个
 * 内置容器）各自要求唯一开始与结束、禁止跨作用域连线、嵌套深度不超过 3 层。
 */

import { rejectReturnGraphErrors } from './rejectReturn.js'
import { validateSubProcessDefinition, parseDefConfig } from './subProcess.js'

/** 逻辑跳转类型：通过 */
const SKIP_TYPE_PASS = 'PASS'

const NODE_TYPE_CODE = { start: 0, between: 1, end: 2, serial: 3, parallel: 4, inclusive: 5, service: 6 }

/**
 * 取节点展示名：优先画布文本，其次节点名属性，最后回落节点编码
 * @param {Object} node 画布节点数据
 * @returns {string} 展示名
 */
const labelOf = (node) => {
  if (!node) {
    return '未知节点'
  }
  const text = node.text && typeof node.text === 'object' ? node.text.value : node.text
  return text || node.properties?.nodeName || node.id || '未命名节点'
}

/** 节点所属作用域：根流程为空串 */
const scopeOf = (node) => node?.properties?.scopeNodeCode || ''

/** 解析节点 nodeConfig（容错） */
const readNodeConfig = (node) => {
  const raw = node?.properties?.nodeConfig
  if (!raw) return {}
  if (typeof raw === 'object') return raw
  try {
    const parsed = parseDefConfig(raw)
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {}
  } catch (e) {
    return {}
  }
}

/** 将画布图转换为子流程校验所需的定义节点列表 */
const toDefinitionNodes = (nodes, edges) => nodes.map((node) => {
  const properties = node.properties || {}
  return {
    nodeCode: node.id,
    nodeName: labelOf(node),
    nodeType: NODE_TYPE_CODE[node.type],
    scopeNodeCode: scopeOf(node) || null,
    nodeConfig: properties.nodeConfig,
    attachedToNodeCode: properties.attachedToNodeCode,
    skipList: edges
      .filter((edge) => edge.sourceNodeId === node.id)
      .map((edge) => ({
        nowNodeCode: edge.sourceNodeId,
        nextNodeCode: edge.targetNodeId,
        skipType: edge.properties?.skipType
      }))
  }
})

/** 校验事件 / 内置子流程互斥，以及内置容器内部开始/结束结构 */
const checkNodeRoleConstraints = (node, nodeById, push) => {
  const properties = node.properties || {}
  const config = readNodeConfig(node)
  const hasCall = config.callActivity !== undefined
  const hasEmbedded = config.embeddedSubProcess && typeof config.embeddedSubProcess === 'object'
  const hasEvent = !!properties.eventType
  if (hasCall) {
    push(node, '外置子流程功能已移除，请删除 callActivity 配置')
  }
  if (hasEvent && hasEmbedded) {
    push(node, '节点不能同时是 事件 / 内置子流程')
  }
  if (hasEmbedded && node.type !== 'between') {
    push(node, '内置子流程只能配置在中间节点上')
  }
  if (hasEmbedded) {
    const embedded = config.embeddedSubProcess
    if (!embedded.startNodeCode || !embedded.endNodeCode) {
      push(node, '内置子流程缺少内部开始 / 结束节点编码')
      return
    }
    const start = nodeById.get(embedded.startNodeCode)
    const end = nodeById.get(embedded.endNodeCode)
    if (!start || start.type !== 'start' || scopeOf(start) !== node.id) {
      push(node, '内置子流程缺少内部开始节点')
    }
    if (!end || end.type !== 'end' || scopeOf(end) !== node.id) {
      push(node, '内置子流程缺少内部结束节点')
    }
  }
}

/**
 * 检查流程图结构
 *
 * @param {Object} graphData `lf.getGraphData()` 的数据
 * @returns {Array<{id: string|null, name: string, message: string}>}
 *          问题列表；id 为空表示流程级问题（画布上无法定位到具体节点）
 */
export const checkFlowNodes = (graphData) => {
  const nodes = graphData?.nodes || []
  const edges = graphData?.edges || []
  const errors = []
  const push = (node, message) => errors.push({
    id: node?.id || null,
    name: node ? labelOf(node) : '流程',
    message
  })

  // 未绘制流程图（后端 NOT_DRAW_FLOW_ERROR）
  if (nodes.length === 0) {
    push(null, '未绘制流程图，不可发布')
    return errors
  }

  const nodeById = new Map(nodes.map(node => [node.id, node]))
  // 出线 / 入线索引：一次遍历供后续多个规则复用
  const outgoing = new Map()
  const incoming = new Map()
  edges.forEach(edge => {
    outgoing.set(edge.sourceNodeId, [...(outgoing.get(edge.sourceNodeId) || []), edge])
    incoming.set(edge.targetNodeId, [...(incoming.get(edge.targetNodeId) || []), edge])
  })

  // 节点编码缺失（后端 LOST_NODE_CODE）：画布节点 id 即节点编码
  nodes.forEach(node => {
    if (!String(node.id ?? '').trim()) {
      push(node, '节点编码缺失')
    }
  })

  // 连线有效性（后端 FLOW_HAVE_USELESS_SKIP / NULL_NODE_CODE）
  edges.forEach(edge => {
    const source = nodeById.get(edge.sourceNodeId)
    const target = nodeById.get(edge.targetNodeId)
    if (!source) {
      push(target, '存在无用的跳转：连线起点已不存在')
    }
    if (!target) {
      push(source, '存在无效的跳转：连线目标节点已不存在')
    }
  })

  // 按作用域分组：根流程（''）与每个内置容器内部各自独立校验
  const scopes = new Map()
  nodes.forEach(node => {
    const scope = scopeOf(node)
    if (!scopes.has(scope)) scopes.set(scope, [])
    scopes.get(scope).push(node)
  })

  scopes.forEach(scopeNodes => {
    const startNodes = scopeNodes.filter(node => node.type === 'start')
    const endNodes = scopeNodes.filter(node => node.type === 'end')
    // 开始 / 结束节点数量（后端 LOST_START_NODE / MUL_START_NODE）
    if (startNodes.length === 0) {
      push(null, '缺少开始节点')
    } else if (startNodes.length > 1) {
      push(null, `存在 ${startNodes.length} 个开始节点，同一流程只能有一个`)
    }
    if (endNodes.length === 0) {
      push(null, '缺少结束节点')
    }

    // 固定节点连线约束（后端 FIXED_NODE_LINE_ERROR）
    startNodes.forEach(node => {
      if ((incoming.get(node.id) || []).length > 0) {
        push(node, '开始节点不允许有入线')
      }
    })
    endNodes.forEach(node => {
      if ((outgoing.get(node.id) || []).length > 0) {
        push(node, '结束节点不允许有出线')
      }
    })

    scopeNodes.forEach(node => {
      checkNodeRoleConstraints(node, nodeById, push)

      const out = outgoing.get(node.id) || []
      const isEnd = node.type === 'end'

      // 死路：非结束节点没有出线，流程会停在这里（后端运行时 NULL_SKIP_TYPE 的成因）
      if (!isEnd && out.length === 0) {
        push(node, '没有后续节点，流程会停在这里')
        return
      }

      // 服务任务节点的出线只能是通过线（后端 SERVICE_TASK_ONLY_PASS）
      if (node.type === 'service' && out.some(edge => edge.properties?.skipType !== SKIP_TYPE_PASS)) {
        push(node, '服务任务节点的出线只能是审批通过线')
      }

      // 不可同时通过 / 退回到多个中间节点，必须先流转到网关（后端 MUL_SKIP_BETWEEN）
      // 与后端 FlowConfigUtil.checkSkipNode 严格对齐：只统计「中间节点 → 中间节点」的出线。
      // 网关（互斥 serial / 并行 parallel / 包容 inclusive）扇出到多个中间节点是合法拓扑，
      // 早先这里只判断了目标节点类型，把网关自身当成源也计入，导致任何多分支网关都误报、保存被挡。
      const toBetween = node.type === 'between'
        ? out.filter(edge => nodeById.get(edge.targetNodeId)?.type === 'between')
        : []
      const passCount = toBetween.filter(edge => edge.properties?.skipType === SKIP_TYPE_PASS).length
      const rejectCount = toBetween.length - passCount
      if (passCount > 1 || rejectCount > 1) {
        push(node, '不可同时通过或退回到多个中间节点，需先经过网关')
      }
    })
  })

  // 事件属性承载节点约束（后端 FIXED_NODE_NO_EVENT / EVENT_NODE_TYPE_INVALID）
  nodes.forEach(node => {
    if (!node.properties?.eventType) {
      return
    }
    if (['start', 'end'].includes(node.type)) {
      push(node, '固定开始 / 结束节点不允许配置事件属性')
    } else if (!['between'].includes(node.type)) {
      push(node, '事件属性只能配置在中间节点上')
    }
  })

  // 子流程结构校验：跨作用域连线、内嵌深度与已移除外置配置检查
  const definitionNodes = toDefinitionNodes(nodes, edges)
  validateSubProcessDefinition({ nodeList: definitionNodes }).forEach((message) => {
    const match = /^\[([^\]]+)\]/.exec(message)
    const code = match ? match[1] : null
    const node = code ? nodeById.get(code) : null
    const text = match ? message.slice(match[0].length) : message
    push(node, text)
  })

  return [...errors, ...rejectReturnGraphErrors(graphData)]
}
