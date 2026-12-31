import test from 'node:test'
import assert from 'node:assert/strict'
import {
  prepareDynamicGroupGraph,
  normalizeDynamicGroupGraph,
  stripDynamicGroupFields,
  validateScopeDrop
} from './scopedDynamicGroup.js'

const embedded = (id, scopeNodeCode = null, extra = {}) => ({
  id,
  type: 'between',
  x: 100,
  y: 100,
  properties: {
    scopeNodeCode,
    nodeConfig: JSON.stringify({ embeddedSubProcess: { startNodeCode: `${id}_start`, endNodeCode: `${id}_end` } }),
    ...extra
  }
})

const graph = {
  nodes: [
    embedded('root'),
    embedded('child', 'root'),
    { id: 'child-start', type: 'start', properties: { scopeNodeCode: 'child' } },
    { id: 'root-start', type: 'start', properties: { scopeNodeCode: 'root' } },
    { id: 'outside', type: 'between', properties: {} }
  ],
  edges: [
    { id: 'real', sourceNodeId: 'root-start', targetNodeId: 'outside' },
    { id: 'virtual', sourceNodeId: 'root', targetNodeId: 'outside', virtual: true }
  ]
}

test('prepareDynamicGroupGraph derives direct children from scopeNodeCode and preserves collapse dimensions', () => {
  const prepared = prepareDynamicGroupGraph(graph, {
    root: { width: 420, height: 300, collapsed: true }
  })
  const root = prepared.nodes.find(node => node.id === 'root')
  assert.deepEqual(root.properties.children, ['child', 'root-start'])
  assert.equal(root.properties.width, 420)
  assert.equal(root.properties.height, 300)
  assert.equal(root.properties.collapsedWidth, 160)
  assert.equal(root.properties.collapsedHeight, 88)
  assert.equal(root.properties.isCollapsed, true)
  assert.equal(prepared.edges.some(edge => edge.virtual), false)
})

test('normalizeDynamicGroupGraph removes forged children and restores scope-derived membership', () => {
  const input = prepareDynamicGroupGraph({
    nodes: graph.nodes.map(node => node.id === 'root'
      ? { ...node, properties: { ...node.properties, children: ['outside', 'forged'] } }
      : node),
    edges: graph.edges
  })
  const normalized = normalizeDynamicGroupGraph(input)
  assert.deepEqual(normalized.nodes.find(node => node.id === 'root').properties.children, ['child', 'root-start'])
  assert.equal(normalized.nodes.find(node => node.id === 'child').properties.children.includes('outside'), false)
})

test('stripDynamicGroupFields removes plugin-only fields but keeps engine properties', () => {
  const prepared = prepareDynamicGroupGraph(graph)
  const stripped = stripDynamicGroupFields(prepared)
  const root = stripped.nodes.find(node => node.id === 'root')
  assert.equal(root.children, undefined)
  assert.equal(root.properties.children, undefined)
  assert.equal(root.properties.nodeConfig.includes('embeddedSubProcess'), true)
  assert.equal(stripped.edges.some(edge => edge.virtual), false)
})

test('validateScopeDrop rejects every cross-scope move and protects internal terminals', () => {
  const connected = validateScopeDrop({
    node: { id: 'root-start', type: 'start', properties: { scopeNodeCode: 'root' } },
    targetContainerId: null,
    graph,
    neighbors: ['outside']
  })
  assert.equal(connected.allowed, false)
  assert.match(connected.message, /内部开始|结束/)

  const isolated = validateScopeDrop({
    node: { id: 'outside', type: 'between', properties: {} },
    targetContainerId: 'root',
    graph,
    neighbors: []
  })
  assert.equal(isolated.allowed, false)
  assert.match(isolated.message, /跨作用域/)
  assert.equal(validateScopeDrop({ node: graph.nodes[3], targetContainerId: 'root', graph }).allowed, true)
})
