import test from 'node:test'
import assert from 'node:assert/strict'
import { relayoutToMimic } from './relayout.js'

function node(id, type, x, y, properties = {}) {
  return { id, type, x, y, text: { value: id }, properties: { ...properties } }
}

function edge(id, sourceNodeId, targetNodeId) {
  return { id, sourceNodeId, targetNodeId, skipType: 'PASS' }
}

test('places boundary event branch beside its second approval task instead of the start layer', () => {
  const nodes = [
    node('start', 'start', 80, 120),
    node('applicant', 'between', 260, 120),
    node('review', 'between', 440, 120),
    node('boundary', 'between', 440, 320, {
      eventType: 'TIMER_BOUNDARY',
      attachedToNodeCode: 'review',
      interrupting: true
    }),
    node('handler', 'between', 660, 320),
    node('end', 'end', 860, 120)
  ]
  const edges = [
    edge('e1', 'start', 'applicant'),
    edge('e2', 'applicant', 'review'),
    edge('e3', 'review', 'end'),
    edge('e4', 'boundary', 'handler'),
    edge('e5', 'handler', 'end')
  ]

  assert.equal(relayoutToMimic(nodes, edges), true)
  const byId = Object.fromEntries(nodes.map(item => [item.id, item]))

  assert.deepEqual([byId.start.y, byId.applicant.y, byId.review.y], [100, 240, 380])
  assert.equal(byId.boundary.y, byId.review.y)
  assert.ok(byId.boundary.x > byId.review.x)
  assert.equal(byId.handler.y, byId.boundary.y + 140)
  assert.equal(byId.handler.x, byId.boundary.x)
  assert.equal(byId.end.y, byId.handler.y + 140)
  assert.ok(byId.end.x > byId.review.x && byId.end.x < byId.boundary.x)
  assert.equal(byId.boundary.properties.width, 260)
  assert.equal(byId.boundary.properties.height, 76)
})

test('keeps a plain linear flow on the center column', () => {
  const nodes = [
    node('start', 'start', 10, 10),
    node('approval', 'between', 10, 10),
    node('end', 'end', 10, 10)
  ]
  const edges = [edge('e1', 'start', 'approval'), edge('e2', 'approval', 'end')]

  assert.equal(relayoutToMimic(nodes, edges), true)
  const byId = Object.fromEntries(nodes.map(item => [item.id, item]))

  assert.equal(byId.start.x, 700)
  assert.equal(byId.approval.x, 700)
  assert.equal(byId.end.x, 700)
  assert.deepEqual([byId.start.y, byId.approval.y, byId.end.y], [100, 240, 380])
})

import { layoutMimicContainers, relayoutToClassicScoped } from './relayout.js'

function scopedGraph() {
  const container = id => node(id, 'between', 0, 0, {
    nodeConfig: JSON.stringify({ embeddedSubProcess: { startNodeCode: id + '_s', endNodeCode: id + '_e' } })
  })
  const scoped = (id, type, scope, x, y, props = {}) => ({
    ...node(id, type, x, y, { ...props, scopeNodeCode: scope }),
    properties: { ...props, scopeNodeCode: scope }
  })
  const nodes = [
    scoped('r_start', 'start', undefined, 0, 0),
    { ...container('c1'), properties: { ...container('c1').properties } },
    scoped('r_end', 'end', undefined, 0, 0),
    scoped('s1', 'start', 'c1', 0, 0),
    { ...container('c2'), ...scoped('c2', 'between', 'c1', 0, 0) },
    scoped('e1', 'end', 'c1', 0, 0),
    scoped('s2', 'start', 'c2', 0, 0),
    scoped('appr', 'between', 'c2', 0, 0),
    scoped('e2', 'end', 'c2', 0, 0)
  ]
  // merge container config onto c2 while preserving scope
  nodes[4].properties = { ...container('c2').properties, scopeNodeCode: 'c1' }
  const edges = [
    edge('1', 'r_start', 'c1'), edge('2', 'c1', 'r_end'),
    edge('3', 's1', 'c2'), edge('4', 'c2', 'e1'),
    edge('5', 's2', 'appr'), edge('6', 'appr', 'e2')
  ]
  return { nodes, edges }
}

test('relayoutToClassicScoped nests child scopes inside parent containers bottom-up', () => {
  const { nodes, edges } = scopedGraph()
  const { layouts } = relayoutToClassicScoped(nodes, edges)
  const byId = Object.fromEntries(nodes.map(n => [n.id, n]))
  for (const id of ['c1', 'c2']) {
    assert.ok(layouts[id].width >= 360 && layouts[id].height >= 220)
  }
  const inside = (childId, parentId) => {
    const child = byId[childId]
    const parent = byId[parentId]
    const halfW = layouts[parentId].width / 2
    const halfH = layouts[parentId].height / 2
    assert.ok(child.x > parent.x - halfW && child.x < parent.x + halfW, `${childId} x inside ${parentId}`)
    assert.ok(child.y > parent.y - halfH && child.y < parent.y + halfH, `${childId} y inside ${parentId}`)
  }
  inside('s1', 'c1')
  inside('e1', 'c1')
  inside('c2', 'c1')
  inside('s2', 'c2')
  inside('appr', 'c2')
  assert.ok(byId.appr.y > byId.c2.y, '内部节点整体位于容器标题行下方')
  assert.equal(byId.appr.x, byId.c2.x)
  inside('e2', 'c2')
  // 节点文字必须随节点一起移动，否则一键整理后旧标签会留在原位与容器标题/其它节点重叠
  for (const id of ['r_start', 'r_end', 's1', 'e1', 's2', 'appr', 'e2']) {
    assert.equal(byId[id].text.x, byId[id].x, `${id} text x follows node`)
    assert.equal(byId[id].text.y, byId[id].y, `${id} text y follows node`)
  }
  for (const id of ['c1', 'c2']) {
    assert.equal(byId[id].text.x, byId[id].x, `${id} container title x`)
    assert.equal(byId[id].text.y, byId[id].y - layouts[id].height / 2 + 24, `${id} container title y`)
    const top = byId[id].y - layouts[id].height / 2
    const members = nodes.filter(n => n.properties?.scopeNodeCode === id)
    for (const member of members) {
      const h = layouts[member.id]?.height ?? 80
      assert.ok(member.y - h / 2 >= top + 63, `${member.id} stays clear of ${id} header`)
    }
  }
})

test('relayoutToClassicScoped keeps gateway label below its node', () => {
  const nodes = [
    node('s', 'start', 0, 80),
    node('g', 'serial', 0, 80),
    node('a', 'between', 0, 80),
    node('e', 'end', 0, 80)
  ]
  const edges = [edge('1', 's', 'g'), edge('2', 'g', 'a'), edge('3', 'a', 'e')]
  relayoutToClassicScoped(nodes, edges)
  const byId = Object.fromEntries(nodes.map(n => [n.id, n]))
  assert.equal(byId.g.text.x, byId.g.x)
  assert.equal(byId.g.text.y, byId.g.y + 40)
  assert.equal(byId.a.text.x, byId.a.x)
  assert.equal(byId.a.text.y, byId.a.y)
})

test('仿钉钉嵌套容器在同一画布包住真实节点，折叠不丢节点和连线', () => {
  const graph = scopedGraph()
  const { nodes, edges } = graph
  const byId = Object.fromEntries(nodes.map(n => [n.id, n]))
  const ids = () => nodes.map(n => [n.id, n.properties.scopeNodeCode, n.properties.nodeConfig])
  const before = ids()
  layoutMimicContainers(graph)
  for (const child of nodes.filter(n => n.properties.scopeNodeCode)) {
    const parent = byId[child.properties.scopeNodeCode]
    assert.ok(Math.abs(child.x - parent.x) + child.width / 2 < parent.width / 2)
    assert.ok(child.y - child.height / 2 >= parent.y - parent.height / 2 + 76)
    assert.ok(child.y + child.height / 2 < parent.y + parent.height / 2)
    assert.ok(child.zIndex > parent.zIndex)
  }
  const endY = byId.r_end.y
  const hidden = layoutMimicContainers(graph, new Set(['c1']))
  assert.equal(hidden.size, 6)
  assert.equal(byId.c1.height, 76)
  assert.ok(byId.r_end.y < endY)
  assert.equal(layoutMimicContainers(graph, new Set(['c2'])).size, 3)
  assert.equal(layoutMimicContainers(graph).size, 0)
  assert.equal(byId.r_end.y, endY)
  assert.deepEqual(ids(), before)
  assert.equal(edges.length, 6)
})

test('uses container preview height and pushes following layers down', () => {
  const nodes = [
    node('start', 'start', 700, 100),
    node('container', 'between', 700, 240),
    node('end', 'end', 700, 380)
  ]
  const edges = [edge('e1', 'start', 'container'), edge('e2', 'container', 'end')]
  const sizeOverrides = new Map([['container', { width: 340, height: 188 }]])

  assert.equal(relayoutToMimic(nodes, edges, sizeOverrides), true)
  const byId = Object.fromEntries(nodes.map(item => [item.id, item]))

  assert.equal(byId.container.width, 340)
  assert.equal(byId.container.height, 188)
  assert.ok(byId.container.y > 240)
  assert.ok(byId.end.y > 400)
})
