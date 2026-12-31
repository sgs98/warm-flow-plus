import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'
import { installScopedDynamicGroup } from '../../classics/js/scopedDynamicGroup.js'
import { getMagnetPosition } from './snapMagnet.js'
import { ensureEmbeddedInternalNodes, removeContainerTreeFromGraph, removeEmbeddedSubtree } from './subProcess.js'

const root = fileURLToPath(new URL('../../../../../', import.meta.url))
const require = createRequire(`${root}/package.json`)
const core = require('@logicflow/core')
const { DynamicGroup } = require('@logicflow/extension/lib/dynamic-group/index.js')
const { DynamicGroupNodeModel } = require('@logicflow/extension/lib/dynamic-group/model.js')
const { History } = require('@logicflow/core/lib/history/index.js')
globalThis.ResizeObserver ||= class { observe() {} disconnect() {} }

// Evaluate the production model against the installed CJS models. The Vite-only @ alias
// and API/style imports cannot load in node:test; none participates in graph semantics.
const source = readFileSync(`${root}/src/components/design/classics/js/between.js`, 'utf8')
  .replace(/^import .*;\s*$/gm, '')
  .replace(/export default [\s\S]*$/, 'return BetweenModel;')
const Between = new Function('RectNode', 'RectNodeModel', 'h', 'DynamicGroupNodeModel',
  'setCommonStyle', 'applyClassicDesignColor', 'handlerFeedback', source)(
  core.RectNode, core.RectNodeModel, core.h, DynamicGroupNodeModel,
  style => style, style => style, () => Promise.resolve({}))

const task = (id, x, y, scope = '', props = {}) => ({
  id, type: 'between', x, y, text: id, properties: { nodeRatio: '0', scopeNodeCode: scope, ...props }
})
const group = (id, x, y, scope = '', props = {}) => task(id, x, y, scope, {
  nodeConfig: JSON.stringify({ embeddedSubProcess: { startNodeCode: `${id}_start`, endNodeCode: `${id}_end` } }), ...props
})

function setup(t, data) {
  const graph = new core.GraphModel({
    container: { getBoundingClientRect: () => ({ width: 1200, height: 900 }) }, width: 1200, height: 900
  })
  // Only the DOM-owning LogicFlow facade is replaced; models, movement, plugin,
  // membership, virtual routing and history are the actual installed implementations.
  const lf = {
    graphModel: graph, extension: {}, options: {},
    register: ({ type, model }) => graph.modelMap.set(type, model),
    on: (...args) => graph.eventCenter.on(...args), off: (...args) => graph.eventCenter.off(...args),
    getNodeModelById: id => graph.getNodeModelById(id), getEdgeModelById: id => graph.getEdgeModelById(id),
    setProperties: (id, properties) => graph.getNodeModelById(id)?.setProperties(properties),
    addNode: (...args) => graph.addNode(...args), deleteNode: id => graph.deleteNode(id),
    deleteEdge: id => graph.deleteEdgeById(id), clearSelectElements: () => graph.clearSelectElements(),
    undo: core.LogicFlow.prototype.undo, redo: core.LogicFlow.prototype.redo
  }
  lf.extension.dynamicGroup = new DynamicGroup({ lf, options: {} })
  lf.history = new History(graph.eventCenter)
  graph.modelMap.set('between', Between)
  graph.modelMap.set('start', core.RectNodeModel)
  graph.modelMap.set('end', core.RectNodeModel)
  graph.modelMap.set('polyline', core.PolylineEdgeModel)
  let config = '{"autoPass":true,"customKey":42}'
  const warnings = []
  const adapter = installScopedDynamicGroup(lf, {
    getConfig: () => config, setConfig: value => { config = value }, warn: message => warnings.push(message),
    alignDroppedNodes: ids => ids.forEach(id => {
      const model = lf.getNodeModelById(id)
      if (!model || model.isGroup || model.properties.scopeNodeCode) return
      const magnet = getMagnetPosition(lf, id)
      if (magnet) graph.moveNode2Coordinate(id, magnet.x, magnet.y)
    })
  })
  graph.graphDataToModel(data)
  lf.history.watch(graph)
  t.after(() => { lf.history.stopWatch?.(); lf.extension.dynamicGroup.destroy() })
  return { lf, graph, adapter, warnings, config: () => JSON.parse(config) }
}

const nestedGraph = () => ({
  nodes: [group('outer', 500, 400, '', { width: 900, height: 600 }), group('inner', 500, 400, 'outer'),
    task('s', 200, 400, 'outer'), task('e', 800, 400, 'outer'), task('member', 500, 400, 'inner')],
  edges: [{ id: 'in', type: 'polyline', sourceNodeId: 's', targetNodeId: 'inner' },
    { id: 'out', type: 'polyline', sourceNodeId: 'inner', targetNodeId: 'e' }]
})

function drop(s, id, x, y) {
  s.graph.eventCenter.emit('node:mousedown', { data: { id } })
  s.graph.moveNode2Coordinate(id, x, y)
  s.graph.eventCenter.emit('node:drop', { data: { id } })
}

test('one ordinary drop with magnetic alignment is one chronological undo/redo step', t => {
  const s = setup(t, { nodes: [task('a', 0, 0), task('b', 100, 100)], edges: [] })
  drop(s, 'a', 104, 200)
  assert.equal(s.lf.getNodeModelById('a').x, 100)
  s.lf.undo()
  assert.equal(s.lf.getNodeModelById('a').x, 0)
  s.lf.redo()
  assert.equal(s.lf.getNodeModelById('a').x, 100)
})

test('rejected cross-scope drag restores exact geometry without magnetic alignment or a history entry', t => {
  const s = setup(t, { nodes: [task('a', 10, 20), task('b', 15, 200), group('g', 500, 400)], edges: [] })
  const before = s.lf.getGraphData()
  const steps = s.lf.history.undos.length
  drop(s, 'a', 500, 400)
  assert.deepEqual(s.lf.getGraphData(), before)
  assert.equal(s.lf.history.undos.length, steps)
  assert.match(s.warnings[0], /跨作用域/)
})

test('expanded embedded containers keep internal nodes and edges visible after graph load', t => {
  const s = setup(t, {
    nodes: [group('container', 500, 400, ''), task('internal-start', 380, 400, 'container', { type: 'start' }),
      task('internal-approval', 500, 400, 'container'), task('internal-end', 620, 400, 'container', { type: 'end' })],
    edges: [{ id: 'inside-1', type: 'polyline', sourceNodeId: 'internal-start', targetNodeId: 'internal-approval' },
      { id: 'inside-2', type: 'polyline', sourceNodeId: 'internal-approval', targetNodeId: 'internal-end' }]
  })
  assert.equal(s.lf.getNodeModelById('container').isCollapsed, false)
  for (const id of ['internal-start', 'internal-approval', 'internal-end']) {
    assert.equal(s.lf.getNodeModelById(id).visible, true)
  }
  for (const id of ['inside-1', 'inside-2']) {
    assert.equal(s.lf.getEdgeModelById(id).visible, true)
  }
})

test('folded child virtual edges survive folding and expanding its parent', t => {
  const s = setup(t, nestedGraph())
  s.adapter.toggle('inner', true)
  const before = s.graph.edges.filter(edge => edge.virtual).map(edge => [edge.sourceNodeId, edge.targetNodeId, edge.startPoint, edge.endPoint])
  s.adapter.toggle('outer', true)
  s.adapter.toggle('outer', false)
  assert.equal(s.lf.getNodeModelById('inner').isCollapsed, true)
  assert.equal(s.lf.getNodeModelById('member').visible, false)
  assert.equal(s.lf.getEdgeModelById('in').visible, false)
  assert.equal(s.lf.getEdgeModelById('out').visible, false)
  assert.deepEqual(s.graph.edges.filter(edge => edge.virtual).map(edge => [edge.sourceNodeId, edge.targetNodeId, edge.startPoint, edge.endPoint]), before)
})

test('collapsed move translates all hidden descendants once and undo restores scope and config', t => {
  const s = setup(t, nestedGraph())
  s.adapter.toggle('outer', true)
  drop(s, 'outer', 550, 430)
  for (const node of s.lf.getGraphData().nodes) {
    const original = nestedGraph().nodes.find(item => item.id === node.id)
    assert.equal(node.x, original.x + 50)
    assert.equal(node.y, original.y + 30)
  }
  assert.equal(s.lf.getNodeModelById('outer').width, 160)
  assert.equal(s.lf.getNodeModelById('outer').height, 88)
  s.lf.undo()
  assert.equal(s.lf.getNodeModelById('outer').x, 500)
  assert.equal(s.lf.getNodeModelById('member').x, 500)
  assert.equal(s.config().subProcessLayouts.outer.collapsed, true)
  s.lf.undo()
  assert.equal(s.lf.getNodeModelById('outer').isCollapsed, false)
  assert.equal(s.config().autoPass, true)
  assert.equal(s.config().customKey, 42)
})

test('full graph export and reload retain hidden members without plugin fields or proxy transitions', t => {
  const s = setup(t, nestedGraph())
  s.adapter.toggle('inner', true)
  s.adapter.toggle('outer', true)
  const exported = s.lf.getGraphData()
  assert.equal(exported.nodes.length, 5)
  assert.equal(exported.edges.length, 2)
  assert.equal(exported.nodes.some(node => node.children || node.properties.children || node.properties.isCollapsed), false)
  s.graph.graphDataToModel(exported)
  assert.equal(s.lf.getNodeModelById('outer').isCollapsed, true)
  assert.equal(s.lf.getNodeModelById('member').visible, false)
  s.adapter.toggle('outer', false)
  assert.equal(s.lf.getNodeModelById('inner').isCollapsed, true)
  assert.equal(s.lf.getEdgeModelById('in').visible, false)
})

test('whole-tree deletion includes collapsed descendants and is a single reversible history operation', t => {
  const s = setup(t, nestedGraph())
  s.adapter.toggle('outer', true)
  s.adapter.checkpoint()
  const removed = removeContainerTreeFromGraph(s.lf.getGraphData(), 'outer')
  s.graph.graphDataToModel({ nodes: removed.nodes, edges: removed.edges })
  s.adapter.checkpoint()
  assert.equal(s.lf.getGraphData().nodes.length, 0)
  s.lf.undo()
  assert.equal(s.lf.getGraphData().nodes.length, 5)
  assert.equal(s.lf.getNodeModelById('outer').isCollapsed, true)
  assert.equal(s.lf.getNodeModelById('member').visible, false)
})

test('protected terminals reject direct delete while explicit role removal can delete the subtree', t => {
  const s = setup(t, { nodes: [group('g', 500, 400), { ...task('g_start', 450, 400, 'g'), type: 'start' },
    { ...task('g_end', 550, 400, 'g'), type: 'end' }], edges: [] })
  assert.equal(s.lf.deleteNode('g_start'), false)
  assert.ok(s.lf.getNodeModelById('g_start'))
  assert.deepEqual(new Set(removeEmbeddedSubtree(s.lf, 'g')), new Set(['g_start', 'g_end']))
  assert.equal(s.lf.getGraphData().nodes.length, 1)
})

test('folded members do not leave visible boundary-attachment graphics', t => {
  const s = setup(t, { nodes: [group('outer', 500, 400), task('host', 470, 400, 'outer'),
    task('boundary', 530, 450, 'outer', { eventType: 'TIMER_BOUNDARY', attachedToNodeCode: 'host' })], edges: [] })
  s.adapter.toggle('outer', true)
  const index = readFileSync(`${root}/src/views/flow-design/index.vue`, 'utf8')
  const fn = index.slice(index.indexOf('function syncBoundaryAttachmentLinks()'), index.indexOf('// ========== 保存前检查'))
  const base = { querySelectorAll: () => [], insertBefore(layer) { this.layer = layer }, firstChild: null }
  const container = { querySelector: () => base }
  const document = { createElementNS: () => ({ children: [], setAttribute() {}, appendChild(node) { this.children.push(node) } }) }
  new Function('containerRef', 'proxy', 'lf', 'document', `${fn};syncBoundaryAttachmentLinks();`)(
    { value: container }, {}, { value: s.lf }, document)
  assert.equal(base.layer?.children.length || 0, 0)
})

test('普通审批切为子流程：外层让位、内部留白、折叠展开与切回后连线贴边', t => {
  const { lf, graph, adapter } = setup(t, {
    nodes: [task('s', 260, 200), task('c', 420, 200, '', { _handlerName: '审批人' }), task('e', 597, 200), task('far', 900, 700)],
    edges: [{ id: 'in', type: 'polyline', sourceNodeId: 's', targetNodeId: 'c' },
      { id: 'out', type: 'polyline', sourceNodeId: 'c', targetNodeId: 'e' }]
  })
  graph.modelMap.set('skip', core.PolylineEdgeModel)
  lf.addEdge = edge => graph.addEdge(edge)
  ensureEmbeddedInternalNodes(lf, 'c', 'c_start', 'c_end', { withApproval: true })
  lf.setProperties('c', { nodeConfig: group('c').properties.nodeConfig })
  const c = lf.getNodeModelById('c')
  const checkEdges = () => {
    assert.equal(lf.getEdgeModelById('in').endPoint.x, c.x - c.width / 2)
    assert.equal(lf.getEdgeModelById('out').startPoint.x, c.x + c.width / 2)
  }
  assert.ok(lf.getNodeModelById('s').x + 50 < c.x - c.width / 2)
  assert.ok(lf.getNodeModelById('e').x - 50 > c.x + c.width / 2)
  assert.equal(lf.getNodeModelById('far').x, 900)
  const members = ['c_start', 'c_approve', 'c_end'].map(id => lf.getNodeModelById(id))
  assert.equal((members[0].x + members[2].x) / 2, c.x)
  assert.equal(members[1].x, c.x)
  for (const member of members) assert.equal(member.y, c.y)
  checkEdges()
  adapter.toggle('c', true)
  assert.equal(lf.getNodeModelById('c_approve').visible, false)
  adapter.toggle('c', false)
  checkEdges()
  removeEmbeddedSubtree(lf, 'c')
  lf.setProperties('c', { nodeConfig: '{}' })
  assert.equal(c.properties._handlerName, '审批人')
  checkEdges()
})
