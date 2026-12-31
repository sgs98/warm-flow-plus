<template>
  <div class="sub-config embedded-config">
    <div class="cfg-row">
      <span class="cfg-label">内部开始：</span>
      <div class="cfg-content">
        <el-input :model-value="local.startNodeCode" readonly class="embedded-code-input" placeholder="未配置" />
      </div>
    </div>
    <div class="cfg-row">
      <span class="cfg-label">内部结束：</span>
      <div class="cfg-content">
        <el-input :model-value="local.endNodeCode" readonly class="embedded-code-input" placeholder="未配置" />
      </div>
    </div>
    <div class="cfg-row">
      <span class="cfg-label">内部节点：</span>
      <div class="cfg-content">
        <span class="cfg-value">{{ memberCount }} 个节点</span>
        <div class="cfg-hint">成员与结构在画布上编辑，最多嵌套 3 层</div>
      </div>
    </div>
  </div>
</template>

<script setup name="EmbeddedSubProcessConfig">
import { computed, ref, watch } from 'vue'

const props = defineProps({
  modelValue: {
    type: Object,
    default: () => ({})
  },
  nodeId: {
    type: String,
    default: ''
  },
  nodes: {
    type: Array,
    default: () => []
  },
  // 容器节点属性上记录的成员数（折叠态隐藏成员不在画布图中时作为兜底）
  memberCount: {
    type: Number,
    default: 0
  }
})

const local = ref({ ...(props.modelValue || {}) })
watch(() => props.modelValue, (value) => {
  local.value = { ...(value || {}) }
}, { deep: true })

const memberCount = computed(() => {
  const scoped = (props.nodes || []).filter(node => {
    const scope = node?.properties?.scopeNodeCode || node?.scopeNodeCode
    return scope && scope === props.nodeId
  }).length
  return Math.max(scoped, Number(props.memberCount) || 0)
})

function validate() {
  const errors = []
  if (!local.value.startNodeCode) errors.push('内置子流程缺少内部开始节点')
  if (!local.value.endNodeCode) errors.push('内置子流程缺少内部结束节点')
  return errors
}

defineExpose({ validate })
</script>

<style scoped lang="scss">
.embedded-config {
  display: flex;
  flex-direction: column;
  gap: 12px;
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Text", "PingFang SC", "Helvetica Neue", "Microsoft YaHei", sans-serif;
}

.cfg-row {
  display: grid;
  grid-template-columns: 96px minmax(0, 1fr);
  align-items: start;
  gap: 8px;
}

.cfg-label {
  text-align: right;
  font-size: 13px;
  font-weight: 600;
  line-height: 32px;
  color: var(--wf-text-primary, #303133);
}

.cfg-content {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.cfg-value {
  line-height: 32px;
  font-size: 13px;
  color: var(--wf-text-regular, #606266);
}

.cfg-hint {
  font-size: 12px;
  line-height: 1.5;
  color: var(--wf-text-secondary, #909399);
}

.embedded-code-input {
  :deep(.el-input__wrapper) {
    border-radius: 10px;
    background-color: var(--wf-bg-white, #fff);
    box-shadow: none;
    border: 1px solid var(--wf-border-light, #dcdfe6);
  }
  :deep(.el-input__inner) {
    color: var(--wf-text-regular, #606266);
    font-size: 12px;
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
    cursor: text;
  }
}

:global(html.dark) .embedded-config {
  .cfg-label { color: var(--wf-text-primary, #e0e0e0); }
  .cfg-value { color: var(--wf-text-regular, #b0b0b0); }
  .cfg-hint { color: var(--wf-text-secondary, #888888); }
  .embedded-code-input {
    :deep(.el-input__wrapper) {
      background-color: rgba(255, 255, 255, 0.06);
      border-color: var(--wf-border-color, #333333);
    }
    :deep(.el-input__inner) { color: var(--wf-text-regular, #b0b0b0); }
  }
}
</style>
