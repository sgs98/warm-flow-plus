// MIT License — LogicFlow 图形成员关系仅为 scopeNodeCode 的派生视图，不是引擎契约。
import { readEmbeddedSubProcess } from '../../classics/js/embeddedSubProcess.js'

const clone = value => JSON.parse(JSON.stringify(value))
const GROUP_FIELDS = ['children', 'isCollapsed', 'collapsedWidth', 'collapsedHeight', 'collapsible',
  'isRestrict', 'autoResize', 'autoToFront', 'transformWithContainer', 'allowEdgeConnect', '_collapsed']

export function stripDynamicGroupFields(graph) {
  return {
    nodes: (graph?.nodes || []).filter(node => !node.virtual).map(node => {
      const next = clone(node)
      delete next.children
      delete next.isGroup
      next.properties = next.properties || {}
      GROUP_FIELDS.forEach(key => { delete next.properties[key] })
      return next
    }),
    edges: (graph?.edges || []).filter(edge => !edge.virtual).map(clone)
  }
}

/** 边界事件视觉上属于宿主所在 scope；容器自身的边界事件不随该容器折叠隐藏。 */
export function scopeOwner(node, nodes) {
  const byId = nodes instanceof Map ? nodes : new Map((nodes || []).map(item => [item.id, item]))
  const visited = new Set()
  let cursor = node
  while (cursor && !visited.has(cursor.id)) {
    visited.add(cursor.id)
    const host = cursor.properties?.attachedToNodeCode
    if (!host) return cursor.properties?.scopeNodeCode || ''
    cursor = byId.get(host)
  }
  return node?.properties?.scopeNodeCode || ''
}

export function prepareDynamicGroupGraph(graph, layouts = {}) {
  const next = stripDynamicGroupFields(graph)
  const byId = new Map(next.nodes.map(node => [node.id, node]))
  const children = new Map(next.nodes.filter(readEmbeddedSubProcess).map(node => [node.id, []]))
  next.nodes.forEach(node => {
    const owner = scopeOwner(node, byId)
    if (owner !== node.id && children.has(owner)) children.get(owner).push(node.id)
  })
  next.nodes.forEach(node => {
    if (!children.has(node.id)) return
    const layout = layouts[node.id] || {}
    Object.assign(node.properties, {
      children: children.get(node.id),
      width: Math.max(360, Number(layout.width) || Number(node.properties.width) || 360),
      height: Math.max(220, Number(layout.height) || Number(node.properties.height) || 220),
      collapsedWidth: 160,
      collapsedHeight: 88,
      isCollapsed: layout.collapsed === true,
      isRestrict: false,
      autoResize: false,
      transformWithContainer: false,
      allowEdgeConnect: true
    })
    node.children = [...node.properties.children]
  })
  return next
}

export const normalizeDynamicGroupGraph = prepareDynamicGroupGraph

export function validateScopeDrop({ node, targetContainerId }) {
  const scope = node?.properties?.scopeNodeCode || ''
  const target = targetContainerId || ''
  if (scope === target) return { allowed: true }
  const protectedTerminal = scope && ['start', 'end'].includes(node?.type)
  return {
    allowed: false,
    message: protectedTerminal ? '内部开始 / 结束节点不能拖出所属容器' : '不允许跨作用域拖入或拖出节点，请在对应子流程内创建节点'
  }
}
