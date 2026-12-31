import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { setImmediate } from 'node:timers/promises'
import { runInNewContext } from 'node:vm'
import { computed, effectScope, nextTick, reactive, ref, watch } from 'vue'
import { parse } from 'vue/compiler-sfc'
import * as rejectReturn from './rejectReturn.js'
import { logicFlowJsonToWarmFlow } from './tool.js'

// 在同一个 Vue 作用域中复用两个面板的 setup，保留实际的节点切换与画布写回逻辑。
function setup(name, props, bindings, result) {
  const source = readFileSync(new URL(`../vue/${name}.vue`, import.meta.url), 'utf8')
  const script = parse(source).descriptor.scriptSetup.content
  const proxy = { $nextTick: nextTick, $refs: { formRef: { validate: async () => true } } }
  return runInNewContext(`${script.slice(script.indexOf('const { proxy }'))}\n;({ ${result} })`, {
    ref, reactive, computed, watch, nextTick, ...rejectReturn, ...bindings,
    getCurrentInstance: () => ({ proxy }), defineProps: () => props, defineEmits: () => () => {},
    defineExpose() {}, onMounted() {}, onBeforeUnmount() {}
  })
}

function panel(t, handlerFeedback = async () => ({ code: 200, data: [] })) {
  const nodes = ['A', 'B'].map((id, index) => ({ id, type: 'between', text: id, x: 100, y: index * 100,
    properties: { nodeRatio: '0', permissionFlag: index ? null : 'user:1@@user:2' } }))
  const props = reactive({ node: nodes[0], nodes, skips: [], lf: {
    updateText() {},
    setProperties(id, patch) { Object.assign(nodes.find(node => node.id === id).properties, patch) }
  } })
  const scope = effectScope()
  t.after(() => scope.stop())
  return scope.run(() => {
    const { form, objId } = setup('propertySetting', props, {
      start: {}, between: {}, serial: {}, parallel: {}, inclusive: {}, end: {}, skip: {}, service: {}
    }, 'form, objId')
    const editor = setup('between', reactive({ modelValue: form, nodeId: objId }), {
      handlerFeedback, nodeExt: async () => ({ code: 200, data: [] })
    }, 'permissionRows, tabCounts, tabsValue, selectTab, addPermission, delPermission, inputBlur, addInitiator, handleUserSelect, validate')
    return {
      ...editor,
      ids: () => Array.from(editor.permissionRows.value, row => row.storageId),
      async select(index) { props.node = nodes[index]; await nextTick() },
      saved: () => JSON.parse(logicFlowJsonToWarmFlow({ nodes, edges: [] })).nodeList.map(node => node.permissionFlag)
    }
  })
}

test('从多人节点切到空节点，手填、增删和切回只影响当前节点的保存值', async t => {
  const p = panel(t)
  p.selectTab('2')
  await setImmediate()
  assert.deepEqual(p.ids(), ['user:1', 'user:2'])
  await p.select(1)
  assert.deepEqual(p.ids(), [])
  assert.equal(p.tabCounts.value['2'], 0)
  p.addPermission()
  p.permissionRows.value[0].storageId = 'user:3'
  p.inputBlur({ target: { value: 'user:3' } }, 0)
  p.addInitiator()
  await nextTick()
  assert.deepEqual(p.saved(), ['user:1@@user:2', 'user:3@@warmFlowInitiator'])
  await p.select(0)
  assert.deepEqual(p.ids(), ['user:1', 'user:2'])
  p.delPermission(0)
  await nextTick()
  await p.select(1)
  assert.deepEqual(p.ids(), ['user:3', 'warmFlowInitiator'])
  assert.deepEqual(p.saved(), ['user:2', 'user:3@@warmFlowInitiator'])
})

test('切换节点后，旧输入框的延迟失焦不会改动空表格', async t => {
  const p = panel(t)
  p.selectTab('2')
  await p.select(1)
  p.inputBlur({ target: { value: 'user:2' } }, 1)
  await nextTick()
  assert.deepEqual(p.ids(), [])
  assert.deepEqual(p.saved(), ['user:1@@user:2', null])
})

test('在输入框内直接快捷保存，不依赖失焦事件写回办理人', async t => {
  const p = panel(t)
  p.selectTab('2')
  await setImmediate()
  p.permissionRows.value[1].storageId = 'user:3'
  await p.validate()
  assert.deepEqual(p.saved(), ['user:1@@user:3', null])
})

test('上一个节点的名称查询晚到，不覆盖当前节点刚选的办理人', async t => {
  let finish
  const p = panel(t, () => new Promise(resolve => { finish = resolve }))
  p.selectTab('2')
  await setImmediate()
  const finishA = finish
  await p.select(1)
  p.handleUserSelect([{ storageId: 'user:3', handlerName: '审批人三' }])
  await nextTick()
  finishA({ code: 200, data: [{ storageId: 'user:1', handlerName: '审批人一' }] })
  await setImmediate()
  assert.deepEqual(p.ids(), ['user:3'])
  assert.equal(p.permissionRows.value[0].handlerName, '审批人三')
  assert.deepEqual(p.saved(), ['user:1@@user:2', 'user:3'])
})

test('办理人页签通过离开校验后仍可连续配置，回显不改变多人的原始顺序', async t => {
  const p = panel(t, async () => ({ code: 200, data: [{ storageId: 'user:2', handlerName: '审批人二' }] }))
  p.selectTab('2')
  await setImmediate()
  assert.deepEqual(p.ids(), ['user:1', 'user:2'])
  assert.equal(p.permissionRows.value[1].handlerName, '审批人二')
  await p.validate()
  await p.select(1)
  assert.equal(p.tabsValue.value, '2')
  assert.deepEqual(p.ids(), [])
})
