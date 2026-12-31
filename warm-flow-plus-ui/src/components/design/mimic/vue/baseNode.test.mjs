import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createSSRApp } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { parse } from 'vue/compiler-sfc'

const source = readFileSync(new URL('./baseNode.vue', import.meta.url), 'utf8')
const template = parse(source).descriptor.template.content

function renderCard(overrides = {}) {
  const app = createSSRApp({
    template,
    directives: { clickOutside: {} },
    setup: () => ({
      isRuntime: true,
      isEmbeddedSubProcess: false,
      isSubProcessNode: false,
      isEvent: false,
      selected: false,
      collapsed: false,
      nodeStyle: {},
      showSpan: true,
      editingNodeName: false,
      nodeName: '提交',
      embeddedSummary: '',
      eventSummary: '',
      showHandler: false,
      handler: '所有人',
      props: { type: 'between' },
      handlerChar: '全',
      collaborativeBadge: '',
      serviceTarget: '',
      serviceTypeLabel: '',
      GEAR_PATH: '',
      BOLT_PATH: '',
      readOnly: false,
      handleLeave() {},
      editNode() {},
      editNodeName() {},
      onTitleClick() {},
      saveNodeName() {},
      deleteNode() {},
      emit() {},
      ...overrides
    })
  })
  return renderToString(app)
}

test('运行图和只读预览普通卡片不显示设计态进入箭头', async () => {
  const runtimeHtml = await renderCard({ isRuntime: true })
  assert.doesNotMatch(runtimeHtml, /mimic-go/)
  const readOnlyHtml = await renderCard({ isRuntime: false, readOnly: true })
  assert.doesNotMatch(readOnlyHtml, /mimic-go/)
  const designerHtml = await renderCard({ isRuntime: false })
  assert.match(designerHtml, /mimic-go/)
})

test('运行图点击节点标题不阻断 LogicFlow 事件，设计态编辑仍阻止冒泡', () => {
  const titleClick = template.match(/<span[^>]*class="mimic-title-text"[^>]*>/)[0]
  assert.doesNotMatch(titleClick, /@click\.stop/)
  assert.match(titleClick, /@click="onTitleClick"/)

  const handlerSource = source.match(/const onTitleClick = \(event\) => \{[\s\S]*?\n\};/)
  assert.ok(handlerSource, '缺少 onTitleClick 处理函数')
  const run = new Function('event', 'props', 'isRuntime', 'editNodeName',
    `${handlerSource[0]}; onTitleClick(event)`)

  let stopped = 0
  let edited = 0
  const event = { stopPropagation: () => { stopped++ } }
  const editNodeName = () => { edited++ }

  run(event, { readOnly: false }, { value: true }, editNodeName)
  run(event, { readOnly: true }, { value: false }, editNodeName)
  assert.equal(stopped, 0)
  assert.equal(edited, 0)

  run(event, { readOnly: false }, { value: false }, editNodeName)
  assert.equal(stopped, 1)
  assert.equal(edited, 1)
})
