import test from 'node:test'
import assert from 'node:assert/strict'
import {
  updateSubProcessLayout,
  removeSubProcessLayout,
  pruneSubProcessLayouts,
  collapsedContainerIds,
  applyLayoutSizesToNodes,
  readSubProcessLayouts
} from '../../classics/js/embeddedSubProcess.js'

const classicEmbeddedNodeConfig = (startNodeCode, endNodeCode) =>
  JSON.stringify({ embeddedSubProcess: { startNodeCode, endNodeCode } })

const n = (id, extra = {}) => ({ id, x: 0, y: 0, text: { value: id, x: 0, y: 0 }, properties: {}, ...extra })

test('subProcessLayouts keep unknown def_config keys and round-trip collapsed state', () => {
  let config = '{"autoPass":true,"customKey":1}'
  config = updateSubProcessLayout(config, 'c1', { width: 420, height: 300, collapsed: true })
  const parsed = JSON.parse(config)
  assert.equal(parsed.autoPass, true)
  assert.equal(parsed.customKey, 1)
  assert.deepEqual(readSubProcessLayouts(config).c1, { width: 420, height: 300, collapsed: true })
  assert.deepEqual(collapsedContainerIds(config), ['c1'])
  config = updateSubProcessLayout(config, 'c1', { collapsed: false })
  assert.deepEqual(collapsedContainerIds(config), [])
  assert.deepEqual(readSubProcessLayouts(config).c1, { width: 420, height: 300, collapsed: false })
  const removed = removeSubProcessLayout(config, 'c1')
  assert.deepEqual(JSON.parse(removed), { autoPass: true, customKey: 1 })
})

test('pruneSubProcessLayouts drops layouts of removed nested containers and keeps valid ones', () => {
  let config = updateSubProcessLayout('{"autoPass":false}', 'outer', { collapsed: true })
  config = updateSubProcessLayout(config, 'inner', { collapsed: true })
  const pruned = pruneSubProcessLayouts(config, ['outer'])
  assert.deepEqual(readSubProcessLayouts(pruned), { outer: { collapsed: true } })
  assert.equal(pruneSubProcessLayouts(pruned, ['outer']), pruned)
  assert.deepEqual(JSON.parse(pruneSubProcessLayouts(config, [])), { autoPass: false })
})

test('applyLayoutSizesToNodes applies saved expanded sizes only to embedded containers', () => {
  const nodes = [
    n('c', { properties: { nodeConfig: classicEmbeddedNodeConfig('s', 'e') } }),
    n('normal')
  ]
  const config = updateSubProcessLayout('', 'c', { width: 500, height: 320, collapsed: true })
  applyLayoutSizesToNodes(nodes, config)
  assert.equal(nodes[0].properties.width, 500)
  assert.equal(nodes[0].height, 320)
  assert.equal(nodes[1].width, undefined)
  assert.equal(nodes[0].properties._collapsed, undefined)
})

import { json2LogicFlowJson, logicFlowJsonToWarmFlow } from './tool.js'

test('collapsed layout and unknown def_config keys round-trip through warm-flow JSON', () => {
  const defConfig = JSON.stringify({
    autoPass: true,
    customKey: 1,
    customMeta: { owner: 'stage' },
    subProcessLayouts: { c1: { width: 420, height: 300, collapsed: true } }
  })
  const definition = {
    flowCode: 'demo', flowName: 'Demo', modelValue: 'CLASSICS', defConfig,
    nodeList: [
      { nodeCode: 'start', nodeType: 0, nodeName: '开始', nodeRatio: '0', coordinate: '100,100', skipList: [
        { id: 'e1', nowNodeCode: 'start', nextNodeCode: 'c1', skipType: 'PASS', coordinate: '120,100;180,100' }
      ] },
      { nodeCode: 'c1', nodeType: 1, nodeName: '内置子流程', nodeRatio: '0', coordinate: '300,200',
        nodeConfig: classicEmbeddedNodeConfig('c1_start', 'c1_end'), skipList: [
          { id: 'e2', nowNodeCode: 'c1', nextNodeCode: 'end', skipType: 'PASS', coordinate: '380,200;440,200' }
        ] },
      { nodeCode: 'end', nodeType: 2, nodeName: '结束', nodeRatio: '0', coordinate: '500,100', skipList: [] },
      { nodeCode: 'c1_start', nodeType: 0, nodeName: '内部开始', nodeRatio: '0', scopeNodeCode: 'c1', coordinate: '300,250', skipList: [] },
      { nodeCode: 'c1_end', nodeType: 2, nodeName: '内部结束', nodeRatio: '0', scopeNodeCode: 'c1', coordinate: '300,350', skipList: [] }
    ]
  }
  const graph = json2LogicFlowJson(definition)
  const output = JSON.parse(logicFlowJsonToWarmFlow(graph))
  assert.equal(output.nodeList.length, 5)
  assert.equal(output.nodeList.find(node => node.nodeCode === 'c1_start').scopeNodeCode, 'c1')
  const savedConfig = JSON.parse(output.defConfig)
  assert.equal(savedConfig.autoPass, true)
  assert.equal(savedConfig.customKey, 1)
  assert.deepEqual(savedConfig.customMeta, { owner: 'stage' })
  assert.deepEqual(savedConfig.subProcessLayouts.c1, { width: 420, height: 300, collapsed: true })
})
