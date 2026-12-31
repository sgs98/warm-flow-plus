import test from 'node:test'
import assert from 'node:assert/strict'
import { json2LogicFlowJson, logicFlowJsonToWarmFlow } from './tool.js'
import { checkFlowNodes } from './flowCheck.js'

const embeddedConfig = JSON.stringify({ embeddedSubProcess: { startNodeCode: 's', endNodeCode: 'e' } })

function baseDefinition(extraNodes = [], extraSkips = []) {
  return {
    flowCode: 'demo',
    flowName: 'Demo',
    modelValue: 'CLASSICS',
    defConfig: '{"autoPass":true,"customKey":1,"customMeta":{"owner":"stage"}}',
    nodeList: [
      { nodeCode: 'start', nodeType: 0, nodeName: '开始', coordinate: '100,100', skipList: [
        { id: 'e1', nowNodeCode: 'start', nextNodeCode: 'c', skipType: 'PASS', coordinate: '150,100;200,100' }
      ] },
      { nodeCode: 'c', nodeType: 1, nodeName: '子流程', coordinate: '250,100', nodeConfig: embeddedConfig, skipList: [
        { id: 'e2', nowNodeCode: 'c', nextNodeCode: 'end', skipType: 'PASS', coordinate: '300,100;350,100' }
      ] },
      { nodeCode: 'end', nodeType: 2, nodeName: '结束', coordinate: '400,100', skipList: [] },
      { nodeCode: 's', nodeType: 0, nodeName: '内部开始', coordinate: '250,60', scopeNodeCode: 'c', skipList: [
        { id: 'e3', nowNodeCode: 's', nextNodeCode: 'inner', skipType: 'PASS', coordinate: '250,60;250,100' }
      ] },
      { nodeCode: 'inner', nodeType: 1, nodeName: '内部审批', coordinate: '250,100', scopeNodeCode: 'c', skipList: [
        { id: 'e4', nowNodeCode: 'inner', nextNodeCode: 'e', skipType: 'PASS', coordinate: '250,100;250,140' }
      ] },
      { nodeCode: 'e', nodeType: 2, nodeName: '内部结束', coordinate: '250,140', scopeNodeCode: 'c', skipList: [] },
      ...extraNodes
    ].map(n => ({ nodeRatio: '0', cooperateType: 'parallel', ...n, skipList: [...(n.skipList || []), ...extraSkips.filter(s => s.nowNodeCode === n.nodeCode)] }))
  }
}

test('json2LogicFlowJson / logicFlowJsonToWarmFlow round-trips scope and defConfig safely', () => {
  const definition = baseDefinition([
    { nodeCode: 'extra', nodeType: 1, nodeName: '服务节点', coordinate: '250,200',
      nodeConfig: JSON.stringify({ extra: 1 }),
      skipList: [] }
  ])
  const graph = json2LogicFlowJson(definition)
  assert.equal(graph.nodes.find(n => n.id === 'inner').properties.scopeNodeCode, 'c')
  assert.equal(graph.defConfig, definition.defConfig)
  const out = JSON.parse(logicFlowJsonToWarmFlow(graph))
  const inner = out.nodeList.find(n => n.nodeCode === 'inner')
  assert.equal(inner.scopeNodeCode, 'c')
  assert.equal(out.nodeList.find(n => n.nodeCode === 'start').scopeNodeCode, undefined)
  const extra = out.nodeList.find(n => n.nodeCode === 'extra')
  assert.equal(JSON.parse(extra.nodeConfig).extra, 1)
  const defConfig = JSON.parse(out.defConfig)
  assert.equal(defConfig.autoPass, true)
  assert.equal(defConfig.customKey, 1)
  assert.equal(defConfig.customMeta.owner, 'stage')
})

test('flowCheck validates each embedded scope independently', () => {
  const definition = baseDefinition()
  const graph = json2LogicFlowJson(definition)
  assert.deepEqual(checkFlowNodes(graph), [])

  // 删除容器内部结束节点：内部作用域应报告缺少结束节点，且容器本身提示缺少内部结束
  const broken = baseDefinition().nodeList.filter(n => n.nodeCode !== 'e')
    .map(n => ({ ...n, skipList: (n.skipList || []).filter(s => s.nextNodeCode !== 'e') }))
  const errors = checkFlowNodes(json2LogicFlowJson({ ...baseDefinition(), nodeList: broken }))
  assert.ok(errors.some(e => e.message.includes('缺少结束节点')))
  assert.ok(errors.some(e => e.id === 'c' && e.message.includes('内置子流程缺少内部结束节点')))
})

test('flowCheck rejects cross-scope edges and legacy callActivity configuration', () => {
  const def = baseDefinition([
    { nodeCode: 'call', nodeType: 1, nodeName: '调用', coordinate: '250,200',
      nodeConfig: JSON.stringify({ callActivity: { subFlowCode: 'child' } }),
      skipList: [{ id: 'bad', nowNodeCode: 'call', nextNodeCode: 'inner', skipType: 'PASS', coordinate: '250,200;250,100' }] }
  ])
  const errors = checkFlowNodes(json2LogicFlowJson(def))
  assert.ok(errors.some(e => e.message.includes('不支持跨子流程作用域连线')))
  assert.ok(errors.some(e => e.id === 'call' && e.message.includes('外置子流程功能已移除')))
})

test('flowCheck rejects node carrying both event and subprocess roles', () => {
  const def = baseDefinition([
    { nodeCode: 'both', nodeType: 1, nodeName: '冲突', eventType: 'TIMER_CATCH', coordinate: '250,220',
      nodeConfig: JSON.stringify({ embeddedSubProcess: { startNodeCode: 's1', endNodeCode: 'e1' } }),
      skipList: [{ id: 'x1', nowNodeCode: 'both', nextNodeCode: 'end', skipType: 'PASS', coordinate: '250,220;400,100' }] }
  ])
  const errors = checkFlowNodes(json2LogicFlowJson(def))
  assert.ok(errors.some(e => e.id === 'both' && e.message.includes('不能同时是')))
})
