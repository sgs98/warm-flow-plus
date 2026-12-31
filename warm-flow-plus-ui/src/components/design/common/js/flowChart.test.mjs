import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse } from 'vue/compiler-sfc'

const source = readFileSync(new URL('../../../../views/flow-design/flowChart.vue', import.meta.url), 'utf8')

test('运行图不显示子流程面包屑和轮次选择器', () => {
  const template = parse(source).descriptor.template.content
  assert.equal(/ScopeBreadcrumb|execution-select|切换执行轮次/.test(template), false)
})

function chartEvents() {
  const handlers = {}
  const node = { id: 'sub', properties: { nodeConfig: { embeddedSubProcess: {} } } }
  const eventCenter = { on: (name, callback) => { handlers[name] = callback } }
  const context = {
    lf: { value: { graphModel: { eventCenter }, getNodeModelById: () => node } },
    defJson: { value: { modelValue: 'MIMIC' } }, isClassics: () => false,
    parseNodeConfigObject: data => data.properties.nodeConfig || {},
    enterChartScope: () => assert.fail('点击容器不应切换作用域'),
    visible: { value: false }, promptContent: {}, tooltipPosition: {},
    tooltipContainerRef: { value: {} }, nextTick: callback => callback()
  }
  const init = source.match(/const initEvent = [\s\S]*?\n};/)[0]
  new Function(...Object.keys(context), `${init}\ninitEvent()`)(...Object.values(context))
  return { handlers, node, context }
}

test('运行图点击子流程卡片和容器均留在原图', () => {
  const { handlers, node } = chartEvents()
  handlers['edit:node']?.({ id: node.id })
  handlers['node:click']({ data: node })
})

test('点击内部审批节点仍在原位显示详情', () => {
  const { handlers, context } = chartEvents()
  const promptContent = [{ name: '审批记录' }]
  handlers['node:click']({ data: { properties: { scopeNodeCode: 'sub', promptContent } },
    e: { clientX: 120, clientY: 200 } })
  assert.equal(context.visible.value, true)
  assert.deepEqual(context.promptContent.value, promptContent)
  assert.deepEqual(context.tooltipPosition.value, { x: 120, y: 120 })
})

test('运行图复用仿钉钉卡片时，状态和边框颜色同步刷新', () => {
  const view = readFileSync(new URL('../../mimic/js/baseNodeView.js', import.meta.url), 'utf8')
  const setHtml = new Function(`return ({${view.match(/setHtml\(rootEl\) \{[\s\S]*?\n  \}/)[0]}}).setHtml`)()
  const props = { status: 1, stroke: 'orange' }
  const model = { properties: {}, text: {}, getNodeStyle: () => ({
    stroke: 'transparent', _statusHex: model.properties.status === 2 ? 'green' : 'orange'
  }) }
  for (const [status, color] of [[2, 'green'], [1, 'orange']]) {
    model.properties.status = status
    setHtml.call({ isMounted: true, props: { model }, r: { component: { props } } })
    assert.equal(props.status, status)
    assert.equal(props.stroke, color)
  }
})
