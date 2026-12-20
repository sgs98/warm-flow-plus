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
