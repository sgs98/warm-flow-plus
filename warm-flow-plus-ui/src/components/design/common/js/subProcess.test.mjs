import test from 'node:test'
import assert from 'node:assert/strict'
import {
  ensureEmbeddedInternalNodes, mergeDefConfig, validateSubProcessDefinition, collectSubtree,
  configureEmbeddedContainer, findEnclosingContainer, extractApprovalConfig, buildNodeConfigJson,
  APPROVAL_PROPERTY_RESET, isEmbeddedContainerNode
} from './subProcess.js'

test('def_config 安全合并保留 autoPass 等未知键，删除键不清空未知键', () => {
  const saved = mergeDefConfig('{"autoPass":true,"customKey":1}', { extra: { owner: 'stage' } })
  const parsed = JSON.parse(saved)
  assert.equal(parsed.autoPass, true)
  assert.equal(parsed.customKey, 1)
  assert.deepEqual(parsed.extra, { owner: 'stage' })
  const cleared = mergeDefConfig(saved, { extra: undefined })
  assert.deepEqual(JSON.parse(cleared), { autoPass: true, customKey: 1 })
})

test('已移除外置子流程：callActivity 配置被校验拒绝', () => {
  const errors = validateSubProcessDefinition({ nodeList: [
    { nodeCode: 'call', nodeType: 1, nodeConfig: JSON.stringify({ callActivity: { subFlowCode: 'child' } }), skipList: [] }
  ] })
  assert.ok(errors.some(e => e.includes('外置子流程功能已移除')))
})

test('4 层嵌套拒绝、跨 scope 边拒绝、容器自包含拒绝', () => {
  const nodes = []
  for (let i = 0; i < 4; i++) {
    nodes.push({ nodeCode: `c${i}`, nodeType: 1, scopeNodeCode: i === 0 ? null : `c${i - 1}`,
      nodeConfig: JSON.stringify({ embeddedSubProcess: { startNodeCode: `s${i}`, endNodeCode: `e${i}` } }), skipList: [] })
    nodes.push({ nodeCode: `s${i}`, nodeType: 0, scopeNodeCode: `c${i}`, skipList: [] })
    nodes.push({ nodeCode: `e${i}`, nodeType: 2, scopeNodeCode: `c${i}`, skipList: [] })
  }
  nodes.find(n => n.nodeCode === 's0').skipList.push({ nowNodeCode: 's0', nextNodeCode: 'c1', skipType: 'PASS' })
  nodes.push({ nodeCode: 'rootStart', nodeType: 0, scopeNodeCode: null, skipList: [{ nowNodeCode: 'rootStart', nextNodeCode: 's0', skipType: 'PASS' }] })
  const errors = validateSubProcessDefinition({ nodeList: nodes })
  assert.ok(errors.some(e => e.includes('超过 3 层')))
  assert.ok(errors.some(e => e.includes('跨子流程作用域连线')))
})

test('整树删除收集后代节点、内部边与附着边界事件', () => {
  const def = { nodeList: [
    { nodeCode: 'c', nodeType: 1, scopeNodeCode: null, nodeConfig: '{"embeddedSubProcess":{"startNodeCode":"s","endNodeCode":"e"}}', skipList: [] },
    { nodeCode: 's', nodeType: 0, scopeNodeCode: 'c', skipList: [{ nowNodeCode: 's', nextNodeCode: 't', skipType: 'PASS' }] },
    { nodeCode: 't', nodeType: 1, scopeNodeCode: 'c', skipList: [{ nowNodeCode: 't', nextNodeCode: 'e', skipType: 'PASS' }] },
    { nodeCode: 'e', nodeType: 2, scopeNodeCode: 'c', skipList: [] },
    { nodeCode: 'innerC', nodeType: 1, scopeNodeCode: 'c', nodeConfig: '{"embeddedSubProcess":{"startNodeCode":"is","endNodeCode":"ie"}}', skipList: [] },
    { nodeCode: 'is', nodeType: 0, scopeNodeCode: 'innerC', skipList: [] },
    { nodeCode: 'ie', nodeType: 2, scopeNodeCode: 'innerC', skipList: [] },
    { nodeCode: 'b1', nodeType: 1, scopeNodeCode: null, attachedToNodeCode: 'c', skipList: [] },
    { nodeCode: 'b2', nodeType: 1, scopeNodeCode: null, attachedToNodeCode: 'b1', skipList: [] }
  ] }
  const subtree = collectSubtree(def, 'c')
  assert.deepEqual(new Set(subtree.innerNodeCodes), new Set(['s', 't', 'e', 'innerC', 'is', 'ie']))
  assert.deepEqual(new Set(subtree.nodeCodes), new Set(['s', 't', 'e', 'innerC', 'is', 'ie', 'b1']))
  assert.ok(subtree.edges.some(e => e.nowNodeCode === 's' && e.nextNodeCode === 't'))
})

import { collectContainerTree, removeContainerTreeFromGraph, containerDepth } from './subProcess.js'

const graphNode = (id, scope, extra = {}) => ({ id, properties: { ...(scope ? { scopeNodeCode: scope } : {}), ...extra } })

test('collectContainerTree and removeContainerTreeFromGraph include nested scopes and boundary branches', () => {
  const graph = {
    nodes: [
      graphNode('root'),
      graphNode('c', null, { nodeConfig: '{"embeddedSubProcess":{}}' }),
      graphNode('s', 'c'),
      graphNode('innerC', 'c'),
      graphNode('is', 'innerC'),
      graphNode('b1', null, { eventType: 'TIMER_BOUNDARY', attachedToNodeCode: 'c' }),
      graphNode('b2', null, { eventType: 'ERROR_BOUNDARY', attachedToNodeCode: 'b1' }),
      graphNode('other', null)
    ],
    edges: [
      { id: 'e1', sourceNodeId: 'root', targetNodeId: 'c' },
      { id: 'e2', sourceNodeId: 'c', targetNodeId: 'b1' },
      { id: 'e3', sourceNodeId: 'b1', targetNodeId: 'other' },
      { id: 'e4', sourceNodeId: 's', targetNodeId: 'innerC' }
    ]
  }
  const tree = collectContainerTree(graph, 'c')
  assert.deepEqual(new Set(tree.memberCodes), new Set(['s', 'innerC', 'is']))
  assert.deepEqual(new Set(tree.boundaryCodes), new Set(['b1', 'b2']))
  const result = removeContainerTreeFromGraph(graph, 'c')
  assert.deepEqual(result.nodes.map(n => n.id), ['root', 'other'])
  assert.deepEqual(result.edges.map(e => e.id), [])
  assert.equal(graph.nodes.length, 8)
})

test('containerDepth walks scope chain', () => {
  const graph = { nodes: [
    graphNode('c1', null),
    graphNode('c2', 'c1'),
    graphNode('c3', 'c2')
  ] }
  assert.equal(containerDepth(graph, 'c1'), 1)
  assert.equal(containerDepth(graph, 'c3'), 3)
})

test('创建子流程时不能把同名外层节点当作内部审批节点', () => {
  const nodes = new Map([['c_approve', { id: 'c_approve', properties: {} }]])
  const edges = []
  const lf = {
    getNodeModelById: id => nodes.get(id),
    getEdgeModelById: id => edges.find(edge => edge.id === id),
    addNode: node => nodes.set(node.id, node),
    addEdge: edge => edges.push(edge)
  }
  const result = ensureEmbeddedInternalNodes(lf, 'c', 'c_start', 'c_end', { withApproval: true })
  assert.equal(nodes.get(result.approveNodeCode).properties.scopeNodeCode, 'c')
  assert.equal(nodes.get('c_approve').properties.scopeNodeCode, undefined)
  assert.deepEqual(edges.map(e => [e.sourceNodeId, e.targetNodeId]),
    [['c_start', result.approveNodeCode], [result.approveNodeCode, 'c_end']])
})

function makeLf(nodes = []) {
  const models = new Map(nodes.map(node => [node.id, {
    ...node,
    properties: { ...(node.properties || {}) }
  }]))
  const edges = []
  const lf = {
    getNodeModelById: id => models.get(id),
    getEdgeModelById: id => edges.find(edge => edge.id === id),
    setProperties: (id, patch) => {
      const model = models.get(id)
      if (!model) return
      model.properties = { ...(model.properties || {}), ...patch }
      if (patch.width) model.width = patch.width
      if (patch.height) model.height = patch.height
    },
    addNode: node => {
      const created = { ...node, properties: { ...(node.properties || {}) } }
      models.set(node.id, created)
      return created
    },
    addEdge: edge => { edges.push(edge); return edge },
    getGraphData: () => ({
      nodes: [...models.values()].map(model => ({
        id: model.id, type: model.type, properties: { ...(model.properties || {}) }
      })),
      edges: [...edges]
    })
  }
  return { lf, models, edges }
}

const containerNode = (id, scope = '') => ({
  id, type: 'between', x: 500, y: 400,
  properties: {
    scopeNodeCode: scope,
    width: 360, height: 220,
    nodeConfig: JSON.stringify({ embeddedSubProcess: { startNodeCode: `${id}_start`, endNodeCode: `${id}_end` } })
  }
})

test('configureEmbeddedContainer 写入容器配置并保留已有 variables 等配置、生成内部节点', () => {
  const { lf, models } = makeLf([
    { id: 'approve', type: 'between', properties: {
      permissionFlag: 'user:1',
      nodeConfig: JSON.stringify({ variables: { owner: 'a' }, copy: { handlers: ['u1'] } })
    } }
  ])
  const result = configureEmbeddedContainer(lf, 'approve', { scopeNodeCode: '' })
  assert.equal(result.ok, true)
  assert.equal(result.id, 'approve')
  assert.deepEqual(result.startNodeCode, 'approve_start')
  assert.deepEqual(result.endNodeCode, 'approve_end')
  const config = JSON.parse(models.get('approve').properties.nodeConfig)
  assert.deepEqual(config.embeddedSubProcess, { startNodeCode: 'approve_start', endNodeCode: 'approve_end' })
  assert.deepEqual(config.variables, { owner: 'a' })
  assert.equal(models.get('approve').width, 360)
  assert.equal(models.get('approve').height, 220)
  assert.equal(models.get('approve_start').properties.scopeNodeCode, 'approve')
  assert.equal(models.get(result.approveNodeCode).properties.scopeNodeCode, 'approve')
  assert.equal(models.get('approve_end').type, 'end')
})

test('configureEmbeddedContainer 拒绝超过 3 层嵌套与编码冲突', () => {
  const { lf, models } = makeLf([
    containerNode('c1'),
    containerNode('c2', 'c1'),
    containerNode('c3', 'c2'),
    { id: 'nested', type: 'between', properties: { scopeNodeCode: 'c3' } },
    { id: 'ok', type: 'between', properties: { scopeNodeCode: 'c2' } }
  ])
  const tooDeep = configureEmbeddedContainer(lf, 'nested', { scopeNodeCode: 'c3' })
  assert.equal(tooDeep.ok, false)
  assert.match(tooDeep.message, /3 层/)
  assert.equal(models.get('nested').properties.nodeConfig, undefined)
  const allowed = configureEmbeddedContainer(lf, 'ok', { scopeNodeCode: 'c2' })
  assert.equal(allowed.ok, true)
  assert.equal(models.get('ok').properties.scopeNodeCode, 'c2')
  assert.equal(isEmbeddedContainerNode(models.get('ok')), true)

  const occupied = makeLf([
    { id: 'node', type: 'between', properties: {} },
    { id: 'node_start', type: 'start', properties: {} }
  ])
  const conflict = configureEmbeddedContainer(occupied.lf, 'node', { scopeNodeCode: '' })
  assert.equal(conflict.ok, false)
  assert.match(conflict.message, /已被占用/)
})

test('extractApprovalConfig 拆出审批办理字段与 copy/groupSign/reject 段', () => {
  const source = {
    permissionFlag: 'user:1', nodeRatio: '1', cooperateType: 'sequence', collaborativeWay: '2',
    anyNodeSkip: 'next', formCustom: 'Y', formPath: '/form', listenerPath: 'leave-on-container',
    ext: { k: 'v' },
    nodeConfig: JSON.stringify({
      variables: { a: 1 },
      __variableMeta: { a: '说明' },
      embeddedSubProcess: { startNodeCode: 's', endNodeCode: 'e' },
      copy: { handlers: ['u1'] },
      groupSign: { groups: [{ members: ['u1'] }] },
      reject: { mode: 'REPLAY' },
      keepMe: 'yes'
    })
  }
  const split = extractApprovalConfig(source)
  assert.deepEqual(split.properties, {
    permissionFlag: 'user:1', nodeRatio: '1', cooperateType: 'sequence', collaborativeWay: '2',
    anyNodeSkip: 'next', formCustom: 'Y', formPath: '/form'
  })
  assert.deepEqual(split.nodeConfig, {
    copy: { handlers: ['u1'] },
    groupSign: { groups: [{ members: ['u1'] }] },
    reject: { mode: 'REPLAY' }
  })
  assert.deepEqual(split.restNodeConfig, {
    variables: { a: 1 }, __variableMeta: { a: '说明' },
    embeddedSubProcess: { startNodeCode: 's', endNodeCode: 'e' }, keepMe: 'yes'
  })
  assert.equal(JSON.parse(buildNodeConfigJson('', split.nodeConfig)).copy.handlers[0], 'u1')
  const merged = JSON.parse(buildNodeConfigJson(JSON.stringify({ variables: { a: 1 } }), split.nodeConfig))
  assert.deepEqual(merged, { variables: { a: 1 }, ...split.nodeConfig })
  assert.deepEqual(APPROVAL_PROPERTY_RESET.permissionFlag, '')
})

test('findEnclosingContainer 按包围盒取最内层容器并排除自身', () => {
  const nodes = [
    containerNode('outer'),
    { ...containerNode('inner', 'outer'), x: 520, y: 420, properties: { ...containerNode('inner', 'outer').properties, width: 200, height: 140 } },
    { id: 'plain', type: 'between', x: 500, y: 400, properties: { width: 360, height: 220 } }
  ]
  assert.equal(findEnclosingContainer(nodes, { x: 520, y: 420 })?.id, 'inner')
  assert.equal(findEnclosingContainer(nodes, { x: 520, y: 420 }, 'inner')?.id, 'outer')
  assert.equal(findEnclosingContainer(nodes, { x: 350, y: 400 })?.id, 'outer')
  assert.equal(findEnclosingContainer(nodes, { x: 350, y: 400 }, 'outer'), null)
  assert.equal(findEnclosingContainer(nodes, { x: 100, y: 100 }), null)
  assert.equal(findEnclosingContainer(nodes, { x: NaN, y: 0 }), null)
})
