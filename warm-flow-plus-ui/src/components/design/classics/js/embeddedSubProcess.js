/**
 * 经典模式内置子流程容器辅助函数。
 * 容器节点本身是普通 flow_node（between），成员关系以 scope_node_code 为准，
 * 展开尺寸与折叠状态由 def_config.subProcessLayouts 持久化。
 */
import { parseDefConfig, mergeDefConfig } from '../../common/js/subProcess.js'

export function readEmbeddedSubProcess(node) {
  const config = parseDefConfig(node?.properties?.nodeConfig ?? node?.nodeConfig)
  return config.embeddedSubProcess && typeof config.embeddedSubProcess === 'object'
    ? config.embeddedSubProcess : null
}

export function readSubProcessLayouts(defConfig) {
  const layouts = parseDefConfig(defConfig).subProcessLayouts
  return layouts && typeof layouts === 'object' && !Array.isArray(layouts) ? layouts : {}
}

export function updateSubProcessLayout(defConfig, containerCode, patch) {
  const layouts = { ...readSubProcessLayouts(defConfig) }
  layouts[containerCode] = { ...(layouts[containerCode] || {}), ...patch }
  return mergeDefConfig(defConfig, { subProcessLayouts: layouts })
}

export function removeSubProcessLayout(defConfig, containerCode) {
  const layouts = { ...readSubProcessLayouts(defConfig) }
  if (!(containerCode in layouts)) return defConfig
  delete layouts[containerCode]
  return mergeDefConfig(defConfig, { subProcessLayouts: Object.keys(layouts).length ? layouts : undefined })
}

/** 清理已不存在的容器布局记录（切换角色 / 删除子树后），避免旧折叠状态污染后续新建容器 */
export function pruneSubProcessLayouts(defConfig, validContainerCodes) {
  const layouts = readSubProcessLayouts(defConfig)
  const valid = validContainerCodes instanceof Set
    ? validContainerCodes
    : new Set(validContainerCodes || [])
  const kept = {}
  let changed = false
  Object.keys(layouts).forEach(code => {
    if (valid.has(code)) kept[code] = layouts[code]
    else changed = true
  })
  if (!changed) return defConfig
  return mergeDefConfig(defConfig, { subProcessLayouts: Object.keys(kept).length ? kept : undefined })
}

export function collapsedContainerIds(defConfig) {
  const layouts = readSubProcessLayouts(defConfig)
  return Object.keys(layouts).filter(code => layouts[code]?.collapsed === true)
}

/** 渲染前把布局记录中的展开尺寸回填到内置容器节点属性 */
export function applyLayoutSizesToNodes(nodes, defConfig) {
  const layouts = readSubProcessLayouts(defConfig)
  ;(nodes || []).forEach(node => {
    if (!readEmbeddedSubProcess(node)) return
    const layout = layouts[node.id]
    const width = Number(layout?.width)
    const height = Number(layout?.height)
    node.properties = node.properties || {}
    if (Number.isFinite(width) && width > 0) {
      node.properties.width = width
      node.width = width
    }
    if (Number.isFinite(height) && height > 0) {
      node.properties.height = height
      node.height = height
    }
  })
}
