<template>
  <div class="design-root" :class="{ 'is-panel-collapsed': panelCollapsed, 'is-simulation': simulationVisible }" :style="headerDiv">
    <!-- 顶部导航栏 -->
      <div class="design-header" v-if="!onlyDesignShow" :class="{ 'simulation-active': simulationSessionActive }">
      <!-- 左侧：流程名称（点击把右侧常驻面板切到流程配置） -->
      <div class="header-left">
        <div class="flow-name-wrapper">
          <el-tooltip content="点击编辑流程编码、名称、类别等配置" placement="bottom" :show-after="500">
            <button type="button" class="flow-name flow-name--editable" @click="openBaseInfo()" v-if="!onlyDesignShow">
                <svg-icon icon-class="flowName"/>
                <span class="flow-name-text">{{ logicJson.flowName || '未命名流程' }}</span>
                <svg class="flow-name-edit-icon" viewBox="0 0 16 16" width="14" height="14" aria-hidden="true">
                  <path d="M11.3 1.7a1.6 1.6 0 0 1 2.3 0l.7.7a1.6 1.6 0 0 1 0 2.3l-8.3 8.3-3.5.9a.5.5 0 0 1-.6-.6l.9-3.5 8.3-8.3z"
                        fill="none" stroke="currentColor" stroke-width="1.4" stroke-linejoin="round"/>
                  <path d="M10.2 2.9l2.9 2.9" stroke="currentColor" stroke-width="1.4"/>
                </svg>
            </button>
            <div class="flow-name" v-else>
                <svg-icon icon-class="flowName"/>
                <span class="flow-name-text">{{ logicJson.flowName || '未命名流程' }}</span>
            </div>
          </el-tooltip>
        </div>
      </div>

      <!-- 中间：占位（原步骤切换已移除，流程配置收进右侧常驻面板） -->
      <div class="header-center"></div>

      <!-- 高频操作：试运行与保存并排，保存按钮在有未保存改动时显示小圆点 -->
      <div class="header-right">
        <el-tooltip :content="simulationSessionActive ? '退出试运行，返回流程设计' : simulationVisible ? '关闭试运行面板' : '使用当前草稿，在画布上自动流转'" placement="bottom">
          <el-button class="simulation-entry-btn" icon="VideoPlay" :class="{ 'is-active': simulationVisible }"
                     :aria-pressed="simulationVisible" :disabled="simulationLoading" @click="openSimulation">
            {{ simulationSessionActive ? '退出试运行' : simulationVisible ? '关闭面板' : '试运行' }}
          </el-button>
        </el-tooltip>
        <el-tooltip :content="dirty ? '有未保存的改动' : '保存流程'" placement="bottom">
          <el-button class="save-btn" size="default" :disabled="simulationSessionActive" @click="saveJsonModel" v-if="!disabled">
            <svg-icon icon-class="save" class="save-icon"/>
            <span>保存</span>
            <i v-if="dirty" class="save-dot" aria-hidden="true"></i>
          </el-button>
        </el-tooltip>
      </div>
    </div>

    <el-header :style="headerStyle">
      <DesignerToolbar
        :can-undo="canUndo" :can-redo="canRedo" :read-only="disabled"
        :simulation-active="simulationSessionActive" :simulation-loading="simulationLoading" :simulation-visible="simulationVisible"
        :selection-mode="selectionMode" :minimap-visible="minimapVisible" :classics="isClassicsModel" :embedded="onlyDesignShow"
        @zoom="zoomViewport" @undo="undoOrRedo(true)" @redo="undoOrRedo(false)"
        @selection="toggleSelectionMode" @minimap="toggleMiniMap" @layout="autoLayoutCanvas" @configure="openBaseInfo()"
        @simulate="openSimulation" @save="saveJsonModel" @download-image="downLoad" @download-json="downJson" @clear="clear"
      />

      <!-- 自定义拖拽侧边栏：延迟显示避免与 LogicFlow DOM 冲突 -->
      <DiagramSidebar
        v-if="sidebarVisible"
        class="diagram-sidebar"
        v-show="!simulationVisible"
        @dragInNode="handleDragInNode"
      />

      <div class="container" ref="containerRef"></div>
      <SimulationDock
        v-if="simulationVisible"
        v-model:variables-text="simulationVariablesText"
        :loading="simulationLoading"
        :error="simulationError"
        :result="simulationResult"
        :session-active="simulationSessionActive"
        :auto-running="simulationAutoRunning"
        :nodes="logicJson.nodes || []"
        :edges="logicJson.edges || []"
        @start="startSimulation"
        @reset="resetSimulation"
        @close="closeSimulation"
      />
      <!-- 画布空态引导：必须是 .container 的「兄弟节点」覆盖层！
           LogicFlow 初始化会接管 .container 的 DOM，若 v-if 元素放在其内部，
           节点计数变化引发的 patch 会在同一 flush 里撞上被销毁的锚点，
           导致 flush 崩溃、$refs 丢失、后续画布重建全部静默失效 -->
      <div class="canvas-empty-guide" v-if="canvasEmpty">
        <svg class="canvas-empty-guide-icon" viewBox="0 0 48 48" aria-hidden="true">
          <rect x="6" y="19" width="14" height="10" rx="2.5" fill="none" stroke="currentColor" stroke-width="2"/>
          <rect x="28" y="19" width="14" height="10" rx="2.5" fill="none" stroke="currentColor" stroke-width="2"/>
          <path d="M20 24h8M24 24v0" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
          <path d="M24 10v9M24 29v9" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-dasharray="2 3"/>
        </svg>
        <p class="canvas-empty-guide-title">画布是空的</p>
        <p class="canvas-empty-guide-desc">从左侧拖入节点开始设计 · 选中节点或连线可编辑属性</p>
      </div>
      <div class="logo-text">warm-flow-plus</div>

      <!-- 侧栏开合把手：贴在侧栏左边缘的竖条，宽屏常驻时也保留。
           这是唯一开合入口（宽屏收起后画布吃满整屏；窄屏收起覆盖层） -->
      <el-tooltip v-if="!simulationVisible" :content="panelCollapsed ? '展开属性面板' : '收起属性面板'" placement="left">
        <button type="button" class="sidebar-handle" :class="{ 'is-collapsed': panelCollapsed }"
                :aria-expanded="!panelCollapsed" aria-controls="wf-design-sidebar"
                :aria-label="panelCollapsed ? '展开属性面板' : '收起属性面板'"
                @click="togglePanel">
          <svg viewBox="0 0 16 16" aria-hidden="true">
            <path d="M9.8 3.6 5.6 8l4.2 4.4" fill="none" stroke="currentColor" stroke-width="1.6"
                  stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </button>
      </el-tooltip>

      <!-- 常驻右侧栏：选中节点 / 连线时是属性面板，未选中时是流程配置。
           只是把原来的「点空白弹抽屉 / 点节点弹抽屉」换成常驻容器，内容切换规则不变。
           必须放在 .container 外面！LogicFlow 初始化会接管 .container 的内部 DOM，
           放在里面会被清掉锚点，之后 Vue 每次 patch Design 子树都会 insertBefore null 崩溃 -->
      <aside id="wf-design-sidebar" class="design-sidebar" v-show="!simulationVisible">
        <!-- 节点 / 边属性：未选中即卸载，下次选中重建（与原先抽屉的 destroy-on-close 等价） -->
        <PropertySetting v-if="nodeClick" ref="propertySettingRef" :node="nodeClick" :lf="lf" :disabled="disabled"
                         :design-model="logicJson.modelValue"
                         :skipConditionShow="skipConditionShow" :nodes="nodes" :skips="skips"
                         :form-path-list="formPathList" @edit-skip="handleEditSkip"></PropertySetting>

        <!-- 流程配置：未选中任何元素时的面板内容。必须常驻（v-show 而非 v-if）——
             用户填的内容只在 BaseInfo 内部，切到节点再切回来不能丢。
             嵌入模式的定义元数据由宿主管理，这里不渲染 -->
        <div class="panel-shell" v-if="!onlyDesignShow" v-show="!nodeClick">
          <div class="panel-header">
            <div class="panel-title">流程配置</div>
            <div class="panel-subtitle">编码、名称、模型等定义信息，随画布一起保存</div>
          </div>
          <div class="panel-body">
            <BaseInfo ref="baseInfoRef" :logic-json="logicJson" :category-list="categoryList"
                      :form-path-list="formPathList" :definition-id="definitionId" :disabled="disabled"
                      @update:flow-name="handleFlowNameUpdate" @update:model-value="handleModelValueUpdate"
                      @update:dirty="handleBaseInfoDirty"/>
          </div>
        </div>

        <!-- 嵌入模式：定义元数据由宿主管理，没有流程配置可填，未选中时给一句占位说明 -->
        <div class="panel-shell" v-if="onlyDesignShow && !nodeClick">
          <div class="panel-header">
            <div class="panel-title">节点属性</div>
          </div>
          <div class="panel-body">
            <p class="panel-empty-tip">选中画布上的节点或连线，在这里编辑属性</p>
          </div>
        </div>
      </aside>
    </el-header>

    <!-- 弹框组件 -->
    <EdgeTooltip
        v-if="tooltipVisible"
        :position="tooltipPosition"
        :tooltipEdge="tooltipEdge"
        :embed-depth="currentEmbedDepth"
        @option-click="handleOptionClick"
        @close-tooltip="tooltipVisible = false"
    />

    <!-- 保存前检查未通过：列出问题，可点击定位到画布上的问题节点 -->
    <el-dialog
      v-model="checkDialogVisible"
      title="保存前检查未通过"
      width="440px"
      :append-to-body="true"
      class="flow-check-dialog"
    >
      <p class="flow-check-desc">以下问题会导致流程发布失败或运行中断，请先修改：</p>
      <ul class="flow-check-list">
        <li
          v-for="(item, index) in checkErrorList"
          :key="index"
          :class="{ 'is-locatable': item.id }"
          @click="locateCheckError(item)"
        >
          <span class="flow-check-name">{{ item.name }}</span>
          <span class="flow-check-message">{{ item.message }}</span>
          <span class="flow-check-action" v-if="item.id">定位</span>
        </li>
      </ul>
      <template #footer>
        <el-button @click="checkDialogVisible = false">知道了</el-button>
      </template>
    </el-dialog>

  </div>
</template>

<script setup name="Design">
import LogicFlow, { OverlapMode } from "@logicflow/core";
import "@logicflow/core/lib/style/index.css";
import {DynamicGroup, InsertNodeInPolyline, Menu, MiniMap, SelectionSelect, Snapshot} from '@logicflow/extension';
import '@logicflow/extension/lib/style/index.css'
import { ElLoading } from 'element-plus'
import PropertySetting from '@/components/design/common/vue/propertySetting.vue'
import { queryDef, saveJson } from "@/api/flow/definition";
import {
    getPreviousNodes,
    isClassics, isGateWay,
    json2LogicFlowJson,
    logicFlowJsonToWarmFlow
} from "@/components/design/common/js/tool";
import { checkFlowNodes } from "@/components/design/common/js/flowCheck";
import { getMagnetPosition, SNAP_EPSILON } from "@/components/design/common/js/snapMagnet";
import {
  relayoutToClassicScoped,
  clearEdgePoints,
  normalizeClassicNodes,
  resetEdgeTextPositions,
  resetHistory
} from "@/components/design/common/js/relayout";
import {
  configureEmbeddedContainer,
  findEnclosingContainer,
  extractApprovalConfig,
  buildNodeConfigJson,
  APPROVAL_PROPERTY_RESET,
  parseDefConfig,
  containerDepth,
  mergeDefConfig,
  collectContainerTree,
  removeContainerTreeFromGraph,
  removeEmbeddedSubtree
} from "@/components/design/common/js/subProcess.js";
import {
  collapsedContainerIds,
  updateSubProcessLayout,
  removeSubProcessLayout,
  pruneSubProcessLayouts,
  applyLayoutSizesToNodes,
  readSubProcessLayouts
} from "@/components/design/classics/js/embeddedSubProcess.js";
import {
  addEmbeddedSubProcessNode,
  genUniqueNodeCode
} from "@/components/design/mimic/js/mimic.js";
import { installScopedDynamicGroup } from "@/components/design/classics/js/scopedDynamicGroup.js";
import { applyLayeredLayout, computeBackEdgeRoutes, computeLayeredLayout, computeEdgeRoutes } from "@/components/design/common/js/autoLayout";
import { renderMimicGraph, updateEdges } from "@/components/design/mimic/js/mimic";
import { ElMessageBox } from 'element-plus';
import StartC from "@/components/design/classics/js/start";
import BetweenC from "@/components/design/classics/js/between";
import ServiceC from "@/components/design/classics/js/service";
import SerialC from "@/components/design/classics/js/serial";
import ParallelC from "@/components/design/classics/js/parallel";
import InclusiveC from "@/components/design/classics/js/inclusive";
import EndC from "@/components/design/classics/js/end";
import SkipC from "@/components/design/classics/js/skip";
import StartM from "@/components/design/mimic/js/start";
import BetweenM from "@/components/design/mimic/js/between";
import ServiceM from "@/components/design/mimic/js/service";
import SerialM from "@/components/design/mimic/js/serial";
import ParallelM from "@/components/design/mimic/js/parallel";
import InclusiveM from "@/components/design/mimic/js/inclusive";
import EndM from "@/components/design/mimic/js/end";
import SkipM from "@/components/design/mimic/js/skip";
import useAppStore from "@/store/app";
import {computed, nextTick, onMounted, onUnmounted, ref, watch} from "vue";
import BaseInfo from "@/components/design/common/vue/baseInfo.vue";
import initClassicsData from "@/components/design/classics/initClassicsData.json";
import initMimicData from "@/components/design/mimic/initMimicData.json";
import {addBetweenNode, addServiceNode, addGatewayNode, addEventNode, gatewayAddNode, removeNode} from "@/components/design/mimic/js/mimic.js";
import EdgeTooltip from "@/components/design/mimic/vue/EdgeTooltip.vue";
import DiagramSidebar from "@/components/design/common/vue/DiagramSidebar.vue";
import { useDark } from '@/composables/useDark';
import { setupAuthListener, cleanupAuthListener, requestAuthFromParent, onRuntimeAuthChange } from '@/utils/runtimeAuth';
import SimulationDock from './SimulationDock.vue'
import DesignerToolbar from './DesignerToolbar.vue'
import { useFlowSimulation } from './useFlowSimulation'

const appStore = useAppStore();
const appParams = computed(() => useAppStore().appParams);

const { proxy } = getCurrentInstance();

const lf = ref(null);
const containerRef = ref(null);
const definitionId = ref();
const nodeClick = ref(null);
const disabled = ref(false);
const propertySettingRef = ref({});
const logicJson = ref({});
// 经典容器由 DynamicGroup 管理可见性与成员随动，不再维护第二份隐藏图。
let classicGroups = null;
const jsonString = ref('');
const skipConditionShow = ref(true);
const nodes = ref([]);
const skips = ref([]);
const categoryList = ref([]);
const formPathList = ref([]);
// 控制侧边栏显示：延迟到 initLogicFlow 完成后显示，避免与 LogicFlow DOM 初始化冲突
const sidebarVisible = ref(false);
// 使用统一的暗黑模式 composable
const { isDark, themeColors, initFromUrl, applyDarkTheme, setupMessageListener, cleanupMessageListener } = useDark();

/**
 * 判断当前是否为移动端/平板设备
 * 通过屏幕宽度 + 触摸能力综合判断（PC 端不生效自动 fitView）
 */
const isMobileDevice = () => {
  // 屏幕宽度 <= 1024px（覆盖平板横屏及以下）或支持触摸且有窄屏
  return window.innerWidth <= 1024 || ('ontouchstart' in window && window.innerWidth <= 1280);
};

/** 仅在移动端/平板执行 fitView（用于新增节点等增量操作，避免 PC 编辑时被打断） */
function fitViewIfMobile() {
  if (isMobileDevice() && lf.value?.fitView) {
    lf.value.fitView(40, 20);
  }
}

/** 自适应显示全部节点（所有端）：打开 / 进入流程设计 / 点击「自适应」按钮时使用 */
function fitViewAll() {
  const lfInst = lf.value;
  const graphModel = lfInst?.graphModel;
  if (!graphModel || !graphModel.nodes?.length) return;
  const root = graphModel.rootEl || containerRef.value;
  const containerWidth = graphModel.width || root?.clientWidth || 0;
  const containerHeight = graphModel.height || root?.clientHeight || 0;
  const transform = graphModel.transformModel;
  const bounds = canvasGraphBounds(graphModel);
  if (!bounds || !transform || !containerWidth || !containerHeight) {
    if (lfInst?.fitView) lfInst.fitView(40, 20);
    return;
  }
  const insets = canvasFitInsets(root);
  const availableWidth = Math.max(1, containerWidth - insets.left - insets.right);
  const availableHeight = Math.max(1, containerHeight - insets.top - insets.bottom);
  // fitView 会把节点较少的流程放大到撑满画布，这里限制最大缩放 100%：
  // 流程大 -> 缩小铺满安全区域；流程小 -> 保持原始大小并在安全区域居中。
  let scale = Math.min(
    (availableWidth - 16) / Math.max(bounds.width, 1),
    (availableHeight - 16) / Math.max(bounds.height, 1),
    1
  );
  scale = Math.max(scale, 0.2);
  transform.resetZoom();
  transform.zoom(scale);
  transform.focusOn(bounds.centerX, bounds.centerY, containerWidth, containerHeight);
  const offsetX = (insets.left + availableWidth / 2) - containerWidth / 2;
  const offsetY = (insets.top + availableHeight / 2) - containerHeight / 2;
  if (offsetX || offsetY) {
    transform.translate(offsetX, offsetY);
  }
}

/** 悬浮工具栏和左侧节点栏覆盖在画布上，适配视图时需要留出安全区 */
function canvasFitInsets(container) {
  const containerRect = container?.getBoundingClientRect?.();
  const insets = { top: 24, left: 24, right: 24, bottom: 24 };
  if (!containerRect) return insets;
  const toolbar = document.querySelector('.design-toolbar');
  if (toolbar) {
    const rect = toolbar.getBoundingClientRect();
    if (rect.height > 0) {
      insets.top = Math.max(insets.top, rect.bottom - containerRect.top + 14);
    }
  }
  const palette = document.querySelector('.diagram-sidebar');
  if (palette && palette.offsetParent !== null) {
    const rect = palette.getBoundingClientRect();
    if (rect.width > 0) {
      insets.left = Math.max(insets.left, rect.right - containerRect.left + 14);
    }
  } else if (isClassics(logicJson.value?.modelValue)) {
    insets.left = Math.max(insets.left, 84);
  }
  return insets;
}

/** 计算所有节点的画布坐标包围盒（含描边） */
function canvasGraphBounds(graphModel) {
  let minX = Infinity;
  let minY = Infinity;
  let maxX = -Infinity;
  let maxY = -Infinity;
  ;(graphModel.nodes || []).forEach(node => {
    const width = Number(node.width) || 0;
    const height = Number(node.height) || 0;
    let strokeWidth = 0;
    try {
      strokeWidth = Number(node.getNodeStyle?.()?.strokeWidth) || 0;
    } catch (error) {
      strokeWidth = 0;
    }
    const halfWidth = width / 2 + strokeWidth;
    const halfHeight = height / 2 + strokeWidth;
    minX = Math.min(minX, node.x - halfWidth);
    maxX = Math.max(maxX, node.x + halfWidth);
    minY = Math.min(minY, node.y - halfHeight);
    maxY = Math.max(maxY, node.y + halfHeight);
  });
  if (![minX, minY, maxX, maxY].every(Number.isFinite)) return null;
  return {
    minX,
    minY,
    maxX,
    maxY,
    width: maxX - minX,
    height: maxY - minY,
    centerX: (minX + maxX) / 2,
    centerY: (minY + maxY) / 2
  };
}

const onlyDesignShow = ref(false);

/* ========== 画布辅助：框选 / 小地图 / 一键整理 ========== */

/** 框选模式：开启后画布空白处拖拽 = 拉框多选（期间画布平移让位给拉框） */
const selectionMode = ref(false);
/** 小地图开关：引擎插件懒创建，打开才渲染第二个 LogicFlow 实例 */
const minimapVisible = ref(false);

/**
 * 切换框选模式。
 *
 * 引擎的框选插件在开启期间会把 stopMoveGraph 置为 true、关闭时自动还原，所以它是一个
 * 显式模式而不是常驻交互：常驻的话画布空白拖拽就没法平移了（平移仍可用滚轮 / 触控板）。
 */
function toggleSelectionMode() {
  const selection = lf.value?.extension?.selectionSelect;
  if (!selection) return;
  if (selectionMode.value) {
    selection.closeSelectionSelect();
    selectionMode.value = false;
    return;
  }
  // 灵敏度：元素完全落在框内才算选中（引擎默认值，与 bpmn.js 的拉框一致）
  selection.setSelectionSense(true, true);
  selection.openSelectionSelect();
  selectionMode.value = true;
}

/** 切换小地图：位置与尺寸由 pluginsOptions.miniMap 决定，贴画布右下角 */
function toggleMiniMap() {
  const miniMap = lf.value?.extension?.miniMap;
  if (!miniMap) return;
  if (minimapVisible.value) {
    miniMap.hide();
    minimapVisible.value = false;
    return;
  }
  miniMap.show();
  minimapVisible.value = true;
}

/**
 * 按经典模式的分层布局重排画布（左 → 右），不弹提示、不做权限判断。
 *
 * 只改节点坐标，不动节点属性与连线定义。整批移动落在历史记录 100ms 的合并窗口内，
 * 因此这是一步可撤销的操作（⌘ / Ctrl + Z 退回整理前）。
 *
 * @returns {boolean} 是否真的移动了节点
 */
function applyAutoLayout() {
  if (!lf.value) return false;
  const gd = lf.value.getGraphData();
  if ((gd.nodes || []).some(node => hasEmbeddedConfig(node))) {
    pushClassicUndo();
    suppressDirty(800);
    const full = getClassicFullGraph();
    const nodes = cloneJson(full.nodes || []);
    const edges = cloneJson(full.edges || []);
    edges.forEach(edge => {
      delete edge.pointsList;
      delete edge.startPoint;
      delete edge.endPoint;
    });
    const previousLayouts = readSubProcessLayouts(logicJson.value.defConfig);
    const { layouts } = relayoutToClassicScoped(nodes, edges);
    const mergedLayouts = {};
    Object.keys(layouts).forEach(code => {
      mergedLayouts[code] = {
        ...(previousLayouts[code]?.collapsed ? { collapsed: true } : {}),
        ...layouts[code]
      };
    });
    logicJson.value.defConfig = mergeDefConfig(logicJson.value.defConfig, {
      subProcessLayouts: Object.keys(mergedLayouts).length ? mergedLayouts : undefined
    });

    nodes.forEach(node => {
      if (node?.properties && Object.prototype.hasOwnProperty.call(node.properties, '_collapsed')) {
        delete node.properties._collapsed;
      }
    });
    applyClassicLayoutsBeforeRender(nodes);
    lf.value.render({ nodes, edges });
    resetEdgeTextPositions(lf.value, true);
    restoreCollapsedFromConfig();
    refreshClassicContainerMeta();
    syncAllNodeContextMenus();
    classicGroups?.checkpoint();
    fitViewAll();
    nextTick(() => {
      scheduleBoundaryAttachmentSync();
    });
    return true;
  }
  const { nodes: nodeModels, edges: edgeModels } = lf.value.graphModel;
  // 只取布局需要的字段，避免在 LogicFlow 的 mobx 模型上挂临时属性
  const nodes = nodeModels.map(node => ({
    id: node.id,
    type: node.type,
    x: node.x,
    y: node.y,
    width: node.width,
    height: node.height
  }));
  const edges = edgeModels.map(edge => ({
    id: edge.id,
    sourceNodeId: edge.sourceNodeId,
    targetNodeId: edge.targetNodeId,
    skipType: edge.properties?.skipType
  }));
  const positions = computeLayeredLayout(nodes, edges);
  if (!applyLayeredLayout(lf.value, positions)) return false;

  // 为每条前进边指定清爽的正交折线，并把条件标签挪到起点右侧（避免默认路由绕远、标签飘到中段）
  const sizeById = new Map(nodes.map(node => [node.id, {
    width: Number.isFinite(node.width) && node.width > 0 ? node.width : 100,
    height: Number.isFinite(node.height) && node.height > 0 ? node.height : 80,
  }]));
  const routeMap = computeEdgeRoutes(positions, sizeById, edges);
  computeBackEdgeRoutes(positions, sizeById, edges).forEach((route, edgeId) => routeMap.set(edgeId, route));
  const graphData = lf.value.getGraphData();
  graphData.edges.forEach(edge => {
    const route = routeMap.get(edge.id);
    if (route) {
      edge.pointsList = route.points;
      if (edge.text) {
        edge.text.x = route.label.x;
        edge.text.y = route.label.y;
      }
    } else {
      // 非前进边：清掉旧折点，交给 LogicFlow 按新坐标重新路由
      delete edge.pointsList;
    }
  });
  lf.value.render(graphData);
  syncAllNodeContextMenus();

  // 整屏重排后自动适配视图，让整理结果完整可见
  fitViewAll();
  return true;
}

/**
 * 一键整理：把自由摆放的经典模式流程重排为左 → 右分层的树状布局。
 *
 * 经典模式的节点方向由模型决定，与画布上现有的坐标无关——「仿钉钉 → 经典」切换后
 * 节点还是竖排坐标，若跟着旧坐标走就会整理成竖排，与经典模式不符。
 */
function autoLayoutCanvas() {
  if (!lf.value || disabled.value || !isClassics(logicJson.value.modelValue)) return;
  if (!applyAutoLayout()) proxy.$modal.msgWarning('画布上没有可整理的节点');
}

const headerStyle = computed(() => {
  return {
    position: "relative",
    zIndex: "2",
    // flex 布局：el-header 占满顶部栏以下的剩余高度，画布在内部 flex:1 自动铺满，
    // 不再用「视口减魔法数」算高度——iframe 嵌入 / 隐藏顶栏 / 移动端地址栏都自适应
    display: "flex",
    flexDirection: "column",
    flex: "1",
    minHeight: "0",
    overflowY: "auto",
    height: "auto",
    padding: "0",
    backgroundColor: "transparent",
    border: "none",
    margin: "0",
    color: "var(--wf-text-primary, #303133)",
  };
});
const headerDiv = computed(() => {
    return {
        backgroundColor: "var(--wf-bg-page, #eef1f6)",
        // 100dvh 精确等于 iframe / 视口高度；不支持 dvh 的老浏览器由 CSS 回退到 100vh
        display: "flex",
        flexDirection: "column",
        height: "100dvh",
        minHeight: "100vh",
        position: "relative",
    };
});

const tooltipVisible = ref(false);
const tooltipPosition = ref({ x: 0, y: 0 });
const tooltipEdge = ref({});

// 常驻侧栏：宽屏固定宽度常驻显示；窄屏（≤1024px）默认收起，展开时覆盖画布（见 .design-sidebar 样式）
const isNarrowViewport = () => window.innerWidth <= 1024;
// 手动开合过的状态记在本地：用户把画布让大了，下次进来不必再收一次
const PANEL_COLLAPSED_KEY = 'warm-flow:design-panel-collapsed';
function readPanelCollapsed() {
  try {
    const saved = localStorage.getItem(PANEL_COLLAPSED_KEY);
    if (saved === '1') return true;
    if (saved === '0') return false;
  } catch (e) {
    // 隐私模式 / 禁用存储：退回按视口判断
  }
  return isNarrowViewport();
}
const panelCollapsed = ref(readPanelCollapsed());

// 侧栏开合 / 宽度变化后画布容器尺寸变了：过渡结束再让 LogicFlow 重算一次，
// 否则 SVG 的鼠标坐标映射还停在旧尺寸上（只 resize，不 fitView，避免缩放跳变）
let _panelResizeTimer = null;
function resizeCanvasAfterPanel() {
  clearTimeout(_panelResizeTimer);
  _panelResizeTimer = setTimeout(() => lf.value?.resize?.(), 260);
}

/** 开合侧栏：把手是唯一的手动入口 */
function togglePanel() {
  panelCollapsed.value = !panelCollapsed.value;
}

// 任何开合（手动 / 选中节点自动展开 / 窄屏点空白自动收起）都同步两件事：
// 记住状态 + 过渡结束后让画布重算尺寸
watch(panelCollapsed, (collapsed) => {
  try {
    localStorage.setItem(PANEL_COLLAPSED_KEY, collapsed ? '1' : '0');
  } catch (e) {
    // 存不下就算了，不影响开合
  }
  resizeCanvasAfterPanel();
});

// 只在「窄 → 宽」跨断点时强制展开：窄屏收起只是覆盖层让位。
// 宽屏下用户手动收起后，普通窗口缩放不应该又把面板弹开
let _wasNarrow = isNarrowViewport();
const onViewportResize = () => {
  const narrow = isNarrowViewport();
  if (_wasNarrow && !narrow) panelCollapsed.value = false;
  _wasNarrow = narrow;
};
window.addEventListener('resize', onViewportResize);

// 画布空态引导：节点数为 0（如清空后）时中央显示引导文案
const canvasNodeCount = ref(0);
const canvasEmpty = computed(() => canvasNodeCount.value === 0);

function updateCanvasNodeCount() {
  if (lf.value?.getGraphData) {
    canvasNodeCount.value = (lf.value.getGraphData().nodes || []).length;
  }
}

// ========== 未保存标记 / 撤销重做可用性 ==========
// 画布上的一切编辑都会进 LogicFlow 历史栈，用 history:change 统一驱动，无需逐处埋点
const dirty = ref(false);
const canvasReady = ref(false);
const canUndo = ref(false);
const canRedo = ref(false);
let definitionLoadInFlight = false;
let definitionAuthWaiting = false;
let definitionAuthSignal = false;
let disposeRuntimeAuthRetry = null;

// 写入 / 清除「校验错误标记」本身也会进历史栈（它不是用户的编辑内容），
// 用一个短窗口屏蔽，避免保存成功后「未保存」小圆点又亮起来
let _suppressDirtyUntil = 0;
function markDirty() {
  if (Date.now() < _suppressDirtyUntil) return;
  dirty.value = true;
}
function suppressDirty(duration = 400) {
  _suppressDirtyUntil = Date.now() + duration;
}

let _boundaryLinkFrame = null;

function scheduleBoundaryAttachmentSync() {
  if (_boundaryLinkFrame != null) return;
  const raf = typeof requestAnimationFrame === 'function'
    ? requestAnimationFrame
    : (callback) => setTimeout(callback, 16);
  _boundaryLinkFrame = raf(() => {
    _boundaryLinkFrame = null;
    syncBoundaryAttachmentLinks();
    if (isClassics(logicJson.value?.modelValue)) {
      refreshClassicContainerMeta();
    }
  });
}

/**
 * 为边界事件绘制附着连线（虚线，无箭头），经典与仿钉钉模式均适用。
 * 边界事件通过 attachedToNodeCode 附着而不是普通流转边，若不画连接会像独立并行分支。
 * 图层插入 LogicFlow 的 .lf-base 内，跟随画布平移/缩放自动变换。
 */
function syncBoundaryAttachmentLinks() {
  const container = containerRef.value || proxy.$refs.containerRef;
  const base = container?.querySelector?.('.lf-base');
  if (!base) return;
  base.querySelectorAll('.wf-boundary-link-layer').forEach(layer => layer.remove());
  const lfInst = lf.value;
  if (!lfInst?.graphModel) return;
  const boundaryTypes = new Set(['TIMER_BOUNDARY', 'MESSAGE_BOUNDARY', 'ERROR_BOUNDARY']);
  const nodes = lfInst.graphModel.nodes || [];
  const links = [];
  nodes.forEach(node => {
    const eventType = String(node?.properties?.eventType || '');
    if (!boundaryTypes.has(eventType)) return;
    const attached = node.properties?.attachedToNodeCode;
    if (!attached) return;
    const host = nodes.find(item => item.id === attached || item.properties?.nodeCode === attached);
    if (!host || node.visible === false || host.visible === false) return;
    const widthOf = item => Number(item.width) || Number(item.properties?.width) || 260;
    const heightOf = item => Number(item.height) || Number(item.properties?.height) || 76;
    const hostWidth = widthOf(host);
    const hostHeight = heightOf(host);
    const eventWidth = widthOf(node);
    const eventHeight = heightOf(node);
    const dx = node.x - host.x;
    const dy = node.y - host.y;
    let start;
    let end;
    let path;
    if (Math.abs(dx) >= Math.abs(dy) * 0.5) {
      const goingRight = dx >= 0;
      start = { x: host.x + (goingRight ? hostWidth / 2 : -hostWidth / 2), y: host.y };
      end = { x: node.x + (goingRight ? -eventWidth / 2 : eventWidth / 2), y: node.y };
      if (Math.abs(start.y - end.y) < 1) {
        path = `M ${start.x} ${start.y} L ${end.x} ${end.y}`;
      } else {
        const midX = (start.x + end.x) / 2;
        path = `M ${start.x} ${start.y} C ${midX} ${start.y}, ${midX} ${end.y}, ${end.x} ${end.y}`;
      }
    } else {
      const goingDown = dy >= 0;
      start = { x: host.x, y: host.y + (goingDown ? hostHeight / 2 : -hostHeight / 2) };
      end = { x: node.x, y: node.y + (goingDown ? -eventHeight / 2 : eventHeight / 2) };
      if (Math.abs(start.x - end.x) < 1) {
        path = `M ${start.x} ${start.y} L ${end.x} ${end.y}`;
      } else {
        const midY = (start.y + end.y) / 2;
        path = `M ${start.x} ${start.y} C ${start.x} ${midY}, ${end.x} ${midY}, ${end.x} ${end.y}`;
      }
    }
    links.push({ path, start });
  });
  if (!links.length) return;
  const ns = 'http://www.w3.org/2000/svg';
  const layer = document.createElementNS(ns, 'g');
  layer.setAttribute('class', 'wf-boundary-link-layer');
  links.forEach(link => {
    const path = document.createElementNS(ns, 'path');
    path.setAttribute('class', 'wf-boundary-link');
    path.setAttribute('d', link.path);
    layer.appendChild(path);
    const anchor = document.createElementNS(ns, 'circle');
    anchor.setAttribute('class', 'wf-boundary-link-anchor');
    anchor.setAttribute('cx', link.start.x);
    anchor.setAttribute('cy', link.start.y);
    anchor.setAttribute('r', 4);
    layer.appendChild(anchor);
  });
  base.insertBefore(layer, base.firstChild);
}

// ========== 保存前检查 ==========
const checkErrorList = ref([]);
const checkDialogVisible = ref(false);

const {
  visible: simulationVisible,
  variablesText: simulationVariablesText,
  loading: simulationLoading,
  error: simulationError,
  result: simulationResult,
  sessionActive: simulationSessionActive,
  autoRunning: simulationAutoRunning,
  open: openSimulation,
  close: closeSimulation,
  reset: resetSimulation,
  start: startSimulation,
  handleNodeClick: handleSimulationNodeClick
} = useFlowSimulation({
  lf,
  logicJson,
  definitionId,
  containerRef,
  suppressDirty,
  collectFullGraphData,
  onResult: handleSimulationResultScope
});

// ========== 仿钉钉与经典共用的全量图 ==========
const isMimicMode = () => !isClassics(logicJson.value?.modelValue);

function cloneJson(value) {
  return JSON.parse(JSON.stringify(value ?? null));
}

function scopeOfNode(node) {
  return node?.properties?.scopeNodeCode || node?.scopeNodeCode || '';
}

function hasEmbeddedConfig(node) {
  const raw = node?.properties?.nodeConfig ?? node?.nodeConfig;
  if (!raw) return false;
  try {
    const parsed = typeof raw === 'object' ? raw : JSON.parse(raw);
    return !!(parsed && parsed.embeddedSubProcess && typeof parsed.embeddedSubProcess === 'object');
  } catch (e) {
    return false;
  }
}

// LogicFlow 的 getGraphData 包含 visible=false 的节点和边。
function collectFullGraphData() {
  return lf.value?.getGraphData() || { nodes: [], edges: [] };
}

// ========== 经典模式：DynamicGroup 作用域适配 + 纯视觉分组 ==========
function getClassicFullGraph() {
  return lf.value ? lf.value.getGraphData() : { nodes: [], edges: [] };
}

function refreshClassicContainerMeta() {
  if (!lf.value || !isClassics(logicJson.value?.modelValue)) return;
  const full = getClassicFullGraph();
  const nodes = lf.value.getGraphData().nodes || [];
  nodes.forEach(node => {
    if (!hasEmbeddedConfig(node)) return;
    if (lf.value.getNodeModelById(node.id)?.isCollapsed) return;
    const count = collectContainerTree(full, node.id).memberCodes.length;
    if (Number(node.properties?._memberCount) !== count) {
      suppressDirty();
      lf.value.setProperties(node.id, { _memberCount: count });
    }
  });
}

function applyClassicLayoutsBeforeRender(nodes) {
  applyLayoutSizesToNodes(nodes, logicJson.value.defConfig);
  (nodes || []).forEach(node => {
    if (node?.properties && Object.prototype.hasOwnProperty.call(node.properties, '_collapsed')) {
      delete node.properties._collapsed;
    }
  });
}

function restoreCollapsedFromConfig() {
  classicGroups?.restoreCollapsed();
}

// 与普通属性、移动、连线编辑共用 LogicFlow 原生历史，不再优先弹出独立快照栈。
function pushClassicUndo() {
  classicGroups?.checkpoint();
}

function setClassicCollapsed(containerId, collapsed) {
  if (!classicGroups?.toggle(containerId, collapsed)) return false;
  refreshClassicContainerMeta();
  markDirty();
  nextTick(() => {
    scheduleBoundaryAttachmentSync();
  });
  return true;
}

function expandClassicContainer(containerId) {
  return setClassicCollapsed(containerId, false);
}

function toggleClassicCollapse(containerId) {
  if (!lf.value || disabled.value || simulationVisible.value || simulationSessionActive.value || !isClassics(logicJson.value?.modelValue)) return;
  const model = lf.value.getNodeModelById(containerId);
  if (model?.isGroup) setClassicCollapsed(containerId, !model.isCollapsed);
}

function drawMimic(graph = collectFullGraphData(), initial = false) {
  const collapsed = new Set(collapsedContainerIds(logicJson.value.defConfig));
  const byId = new Map(graph.nodes.map(node => [node.id, node]));
  for (const node of graph.nodes.filter(hasEmbeddedConfig)) {
    const { memberCodes } = collectContainerTree(graph, node.id);
    node.properties._embeddedCount = memberCodes.length;
    node.properties._embeddedNested = memberCodes.some(code => hasEmbeddedConfig(byId.get(code)));
  }
  renderMimicGraph(lf.value, graph, collapsed, initial);
  const data = collectFullGraphData();
  logicJson.value.nodes = data.nodes;
  logicJson.value.edges = data.edges;
  updateCanvasNodeCount();
  nextTick(syncBoundaryAttachmentLinks);
}

function revealMimicNodes(ids) {
  let changed = false;
  const collapsed = new Set(collapsedContainerIds(logicJson.value.defConfig));
  for (const id of ids) {
    let scope = scopeOfNode(lf.value.getNodeModelById(id));
    const seen = new Set();
    while (scope && !seen.has(scope)) {
      seen.add(scope);
      if (collapsed.delete(scope)) {
        logicJson.value.defConfig = updateSubProcessLayout(logicJson.value.defConfig, scope, { collapsed: false });
        changed = true;
      }
      scope = scopeOfNode(lf.value.getNodeModelById(scope));
    }
  }
  if (changed) drawMimic();
}

const currentEmbedDepth = computed(() => {
  const scope = scopeOfNode(tooltipEdge.value?.sourceNode);
  return scope ? containerDepth(collectFullGraphData(), scope) : 0;
});

// 一个网关操作会生成多个节点，全部继承原连线所属作用域。
function mutateMimic(sourceId, mutate) {
  if (disabled.value || simulationSessionActive.value) return;
  const scope = scopeOfNode(lf.value.getNodeModelById(sourceId));
  const existing = scope && new Set(lf.value.graphModel.nodes.map(node => node.id));
  mutate();
  if (scope) {
    for (const node of lf.value.graphModel.nodes) {
      if (!existing.has(node.id) && !scopeOfNode(node)) node.setProperties({ scopeNodeCode: scope });
    }
  }
  if (lf.value.graphModel.nodes.some(hasEmbeddedConfig)) drawMimic();
  markDirty();
}

/** 删除节点：内置容器二次确认后整树删除 + 可撤销 */
async function handleMimicDeleteNode(id) {
  if (!lf.value || disabled.value || simulationSessionActive.value) return;
  const nodeModel = lf.value.getNodeModelById(id);
  if (!nodeModel) return;
  if (nodeModel.type === 'start' || nodeModel.type === 'end') {
    proxy.$modal.msgWarning('开始 / 结束节点不可删除');
    return;
  }
  if (hasEmbeddedConfig(nodeModel)) {
    const label = nodeModel.text?.value || nodeModel.properties?.nodeName || id;
    try {
      await ElMessageBox.confirm(
        `删除内置子流程「${label}」将同时删除其内部全部节点、嵌套子流程及附着的边界事件分支，是否继续？`,
        '删除内置子流程',
        { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
      );
    } catch (e) {
      return;
    }
    const tree = collectContainerTree(collectFullGraphData(), id);
    removeNode(lf.value, nodeModel);
    for (const code of tree.allCodes) {
      if (lf.value.getNodeModelById(code)) lf.value.deleteNode(code);
      logicJson.value.defConfig = removeSubProcessLayout(logicJson.value.defConfig, code);
    }
    drawMimic();
    markDirty();
    return;
  }
  mutateMimic(id, () => removeNode(lf.value, nodeModel));
}

/** 经典模式复制节点：禁止复制内置容器与子流程内部节点（避免产生悬空作用域副本） */
function handleClassicCopyNode(id) {
  const model = lf.value?.getNodeModelById(id);
  if (!model) return;
  if (hasEmbeddedConfig(model)) {
    proxy.$modal.msgWarning('内置子流程容器不支持复制');
    return;
  }
  if (model.properties?.scopeNodeCode) {
    proxy.$modal.msgWarning('子流程内部节点不支持复制');
    return;
  }
  lf.value.cloneNode(id);
}

async function deleteClassicNode(id) {
  if (!lf.value) return;
  const model = lf.value.getNodeModelById(id);
  if (!model) return;
  if (model.properties?.scopeNodeCode && (model.type === 'start' || model.type === 'end')) {
    proxy.$modal.msgWarning('子流程内部开始 / 结束节点不可删除');
    return;
  }
  if (hasEmbeddedConfig(model)) {
    const label = model.text?.value || model.properties?.nodeName || id;
    try {
      await ElMessageBox.confirm(
        `删除内置子流程「${label}」将同时删除其内部全部节点、嵌套子流程及附着的边界事件分支，是否继续？`,
        '删除内置子流程',
        { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
      );
    } catch (e) {
      return;
    }
    pushClassicUndo();
    // 整树删除基于全量图（含折叠隐藏成员与嵌套容器），确保零遗漏
    const full = getClassicFullGraph();
    const removed = removeContainerTreeFromGraph(full, id);
    let defConfig = logicJson.value.defConfig;
    removed.removedCodes.forEach(code => {
      defConfig = removeSubProcessLayout(defConfig, code);
    });
    logicJson.value.defConfig = defConfig;

    suppressDirty(800);
    lf.value.render({ nodes: cloneJson(removed.nodes), edges: cloneJson(removed.edges) });
    resetEdgeTextPositions(lf.value);
    classicGroups?.checkpoint();
    refreshClassicContainerMeta();
    syncAllNodeContextMenus();
    updateCanvasNodeCount();
    markDirty();
    nextTick(() => {
      scheduleBoundaryAttachmentSync();
    });
    return;
  }
  lf.value.deleteNode(id);
  updateCanvasNodeCount();
}

function handleAddEmbeddedSubProcess(edge) {
  const sourceModel = lf.value.getNodeModelById(edge?.sourceNodeId);
  const scope = scopeOfNode(sourceModel);
  if (scope && containerDepth(collectFullGraphData(), scope) >= 3) {
    proxy.$modal.msgWarning('最多支持 3 层嵌套');
    return;
  }
  const code = genUniqueNodeCode('embedded', collectFullGraphData().nodes);
  const created = addEmbeddedSubProcessNode(lf.value, edge, code);
  if (!created) return;
  const configured = configureEmbeddedContainer(lf.value, created.id, { scopeNodeCode: scope });
  if (!configured.ok) {
    proxy.$modal.msgWarning(configured.message || '无法创建内置子流程');
    return;
  }
}

/** 把当前画布上内置子流程容器的节点信息刷新到属性面板与右键菜单 */
async function refreshAfterEmbeddedRoleChange(id) {
  if (!lf.value) return;
  if (isMimicMode()) {
    drawMimic();
  } else {
    syncAllNodeContextMenus();
    classicGroups?.syncMembership();
    refreshClassicContainerMeta();
  }
  propertySettingRef.value?.syncPanelGraph?.();
  // 属性面板按节点角色渲染不同分区，角色切换后重建一次面板，避免沿用旧表单结构
  if (nodeClick.value && nodeClick.value.id === id) {
    nodeClick.value = null;
    await nextTick();
    const model = lf.value?.getNodeModelById(id);
    if (model) showProperty(model);
  }
}

/** 查找容器内部的默认审批节点（优先 `<容器编码>_approve`，否则取同作用域第一个审批节点） */
function findInnerApprovalModel(containerId) {
  const members = (collectFullGraphData().nodes || []).filter(node =>
    scopeOfNode(node) === containerId
    && node.type === 'between'
    && !hasEmbeddedConfig(node)
    && !node.properties?.eventType);
  const preferred = members.find(node => node.id === `${containerId}_approve`) || members[0];
  return preferred ? lf.value.getNodeModelById(preferred.id) : null;
}

function embeddedNodeLabel(model) {
  return model?.text?.value || model?.properties?.nodeName || model?.id || '节点';
}

/**
 * 普通审批节点 → 内置子流程容器（右键菜单显式转换）。
 * 原审批节点的办理人 / 完成方式 / 驳回 / 表单 / 抄送等配置迁到自动生成的内部审批节点，
 * 容器本身只保留容器结构配置（variables、listener 等继续留在容器上）。
 */
async function convertApprovalToEmbedded(id) {
  if (!lf.value || disabled.value || simulationSessionActive.value || !id) return;
  const before = lf.value.getNodeModelById(id);
  if (!before || before.type !== 'between' || hasEmbeddedConfig(before)) return;
  if (before.properties?.eventType) {
    proxy.$modal.msgWarning('事件节点不能转为内置子流程');
    return;
  }
  const label = embeddedNodeLabel(before);
  try {
    await ElMessageBox.confirm(
      `将「${label}」转为内置子流程？将自动创建内部开始 / 审批 / 结束节点，并把当前办理人、完成方式、驳回、抄送、表单配置迁到内部审批节点。`,
      '转为内置子流程',
      { confirmButtonText: '转为子流程', cancelButtonText: '取消', type: 'warning' }
    );
  } catch (e) {
    return;
  }
  if (disabled.value || simulationSessionActive.value) return;
  const model = lf.value.getNodeModelById(id);
  if (!model || hasEmbeddedConfig(model)) return;
  const configured = configureEmbeddedContainer(lf.value, id, {
    scopeNodeCode: scopeOfNode(model) || ''
  });
  if (!configured.ok) {
    proxy.$modal.msgWarning(configured.message || '无法转为内置子流程');
    return;
  }
  // 配置迁移：先取容器节点上的审批配置（此时 nodeConfig 已含 embeddedSubProcess，发包时会把该段留在容器）
  const extracted = extractApprovalConfig({ ...(model.properties || {}) });
  const inner = lf.value.getNodeModelById(configured.approveNodeCode);
  if (inner) {
    const innerPatch = { ...extracted.properties };
    const innerNodeConfig = buildNodeConfigJson(inner.properties?.nodeConfig, extracted.nodeConfig);
    if (innerNodeConfig) innerPatch.nodeConfig = innerNodeConfig;
    if (Object.keys(innerPatch).length > 0) lf.value.setProperties(inner.id, innerPatch);
  }
  lf.value.setProperties(id, {
    ...APPROVAL_PROPERTY_RESET,
    nodeConfig: JSON.stringify(extracted.restNodeConfig)
  });
  await refreshAfterEmbeddedRoleChange(id);
}

/**
 * 内置子流程容器 → 普通审批节点（右键菜单显式转换）。
 * 先尝试把内部审批节点的审批配置迁回本节点，再整树删除内部节点 / 嵌套容器 / 附着边界事件。
 */
async function convertEmbeddedToApproval(id) {
  if (!lf.value || disabled.value || simulationSessionActive.value || !id) return;
  const before = lf.value.getNodeModelById(id);
  if (!before || !hasEmbeddedConfig(before)) return;
  const label = embeddedNodeLabel(before);
  try {
    await ElMessageBox.confirm(
      `将「${label}」转为普通审批？将删除其内部节点、嵌套子流程及附着的边界事件；内部审批节点的办理人等配置会迁回本节点。`,
      '转为普通审批',
      { confirmButtonText: '转为普通审批', cancelButtonText: '取消', type: 'warning' }
    );
  } catch (e) {
    return;
  }
  if (disabled.value || simulationSessionActive.value) return;
  const model = lf.value.getNodeModelById(id);
  if (!model || !hasEmbeddedConfig(model)) return;
  const inner = findInnerApprovalModel(id);
  const extracted = inner
    ? extractApprovalConfig({ ...(inner.properties || {}) })
    : { properties: {}, nodeConfig: {} };
  const containerConfig = parseDefConfig(model.properties?.nodeConfig);
  const restContainerConfig = { ...containerConfig };
  delete restContainerConfig.embeddedSubProcess;
  removeEmbeddedSubtree(lf.value, id);
  lf.value.setProperties(id, {
    ...extracted.properties,
    nodeConfig: buildNodeConfigJson(restContainerConfig, extracted.nodeConfig)
  });
  await refreshAfterEmbeddedRoleChange(id);
}

function handleSimulationResultScope(result) {
  if (isMimicMode() && result?.success) revealMimicNodes(result.pendingNodes || []);
}

/** 焦点是否落在可输入元素上：快捷键不应劫持正常输入 */
function isEditableTarget(target) {
  return !!target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable);
}

function clearCheckErrors() {
  if (!lf.value?.getGraphData) return;
  lf.value.getGraphData().nodes.forEach(node => {
    if (node.properties?.__checkError) {
      lf.value.setProperties(node.id, { __checkError: '' });
    }
  });
}

/**
 * 跑一次保存前检查：把问题节点在画布上标红，并弹出清单。
 * @returns {Array} 问题列表（空数组表示通过）
 */
function runFlowCheck() {
  if (!lf.value?.getGraphData) return [];
  suppressDirty();
  clearCheckErrors();
  const graphData = collectFullGraphData();
  const errors = checkFlowNodes(graphData);
  if (isMimicMode()) {
    const messageById = new Map();
    errors.forEach(item => { if (item.id) messageById.set(item.id, item.message); });
    ;(lf.value.getGraphData().nodes || []).forEach(node => {
      if (messageById.has(node.id)) {
        suppressDirty();
        lf.value.setProperties(node.id, { __checkError: messageById.get(node.id) });
      }
    });
    graphData.nodes.filter(hasEmbeddedConfig)
      .forEach(container => {
        const tree = collectContainerTree(graphData, container.id);
        const count = tree.memberCodes.filter(code => messageById.has(code)).length;
        if (count > 0) {
          suppressDirty();
          lf.value.setProperties(container.id, { __checkError: `内部含 ${count} 项待完善配置` });
        }
      });
  } else {
    const hiddenErrorIds = new Set();
    errors.forEach(item => {
      if (!item.id) return;
      const model = lf.value.getNodeModelById(item.id);
      if (!model) return;
      suppressDirty();
      lf.value.setProperties(item.id, { __checkError: item.message });
      if (!model.visible) hiddenErrorIds.add(item.id);
    });
    if (hiddenErrorIds.size) {
      const full = getClassicFullGraph();
      lf.value.graphModel.nodes.filter(node => node.isGroup && node.isCollapsed).forEach(container => {
        const count = collectContainerTree(full, container.id).memberCodes.filter(id => hiddenErrorIds.has(id)).length;
        if (count) lf.value.setProperties(container.id, { __checkError: `内部含 ${count} 项待完善配置` });
      });
    }
  }

  checkErrorList.value = errors;
  if (errors.length === 0) {
    checkDialogVisible.value = false;
    return errors;
  }
  checkDialogVisible.value = true;
  // 自动定位到第一个能在画布上找到的问题节点，省得用户自己在大图里找
  const first = errors.find(item => item.id);
  if (first) proxy.$nextTick(() => locateCheckError(first, false));
  return errors;
}

/**
 * 打开某条边的属性：网关面板的「分支条件」列表点编辑时调用。
 * 就地切换右侧面板内容（不卸载重开），避免来回切换打断操作。
 * @param {string} edgeId 边 id
 */
function handleEditSkip(edgeId) {
  const edgeModel = lf.value?.getEdgeModelById(edgeId);
  if (!edgeModel) return;
  skipConditionShow.value = true;
  showProperty(edgeModel);
}

/**
 * 定位到问题节点：选中 + 视口居中 + 右侧属性面板切到该节点
 * @param {Object} item 检查结果项
 * @param {boolean} closeDialog 是否关闭检查清单弹窗
 */
async function locateCheckError(item, closeDialog = true) {
  if (!item?.id || !lf.value) return;
  if (closeDialog) checkDialogVisible.value = false;
  if (isMimicMode()) {
    revealMimicNodes([item.id]);
    await nextTick();
  }
  if (isClassics(logicJson.value?.modelValue) && lf.value.getNodeModelById(item.id)?.visible === false) {
    // 目标节点在折叠隐藏子树内：自动展开祖先折叠容器后定位
    const fullNodes = getClassicFullGraph().nodes;
    const byId = new Map(fullNodes.map(node => [node.id, node]));
    const collapsedAncestors = [];
    let cursor = byId.get(item.id);
    const seen = new Set();
    while (cursor && !seen.has(cursor.id)) {
      seen.add(cursor.id);
      const scope = cursor.properties?.scopeNodeCode;
      if (!scope) break;
      if (lf.value.getNodeModelById(scope)?.isCollapsed) collapsedAncestors.push(scope);
      cursor = byId.get(scope);
    }
    // 由外向内依次展开（祖先先可见，后代折叠容器才能被展开）
    collapsedAncestors.reverse().forEach(containerId => {
      if (lf.value.getNodeModelById(containerId)?.isCollapsed) {
        expandClassicContainer(containerId, { pushUndo: false, markDirty: false });
      }
    });
    if (collapsedAncestors.length > 0) {
      await nextTick();
      await nextTick();
    }
  }
  const model = lf.value.getNodeModelById(item.id);
  if (!model) return;
  lf.value.clearSelectElements();
  lf.value.selectNodeById(item.id);
  if (typeof lf.value.focusOn === 'function') {
    lf.value.focusOn({ x: model.x, y: model.y });
  }
  showProperty(model);
}

/**
 * 全局键盘快捷键：
 * - Cmd/Ctrl + S：保存流程（替代伸手找按钮）
 * - Cmd/Ctrl + Z（按住 Shift 为重做）：撤销 / 重做
 * - Delete / Backspace：删除选中元素（经典模式由 LogicFlow 内置键盘处理，这里补齐仿钉钉模式）
 *
 * 焦点落在输入控件里时一律不劫持：输入框内的删除 / 撤销是正常编辑行为。
 */
function onGlobalKeydown(e) {
  if (simulationSessionActive.value) return;
  const isMod = e.metaKey || e.ctrlKey;
  if (isMod && (e.key === 's' || e.key === 'S')) {
    e.preventDefault();
    if (!disabled.value) saveJsonModel();
    return;
  }
  if (isEditableTarget(e.target)) return;
  if (isMod && (e.key === 'z' || e.key === 'Z')) {
    e.preventDefault();
    if (e.shiftKey ? canRedo.value : canUndo.value) undoOrRedo(!e.shiftKey);
    return;
  }
  if ((e.key === 'Delete' || e.key === 'Backspace') && !disabled.value && lf.value && !isClassics(logicJson.value.modelValue)) {
    const elements = lf.value.getSelectElements(true);
    if (elements && (elements.nodes.length || elements.edges.length)) {
      e.preventDefault();
      const nodeIds = elements.nodes.map((node) => node.id);
      const edgeIds = elements.edges.map((edge) => edge.id);
      lf.value.clearSelectElements();
      (async () => {
        for (const id of nodeIds) {
          await handleMimicDeleteNode(id);
        }
        for (const id of edgeIds) {
          if (lf.value?.getEdgeModelById(id)) lf.value.deleteEdge(id);
        }

      })();
    }
  }
}

/**
 * 关闭 / 刷新页面拦截：画布上有未保存改动时让浏览器弹确认，
 * 避免「改完直接关标签页」把配置丢掉。同源嵌入时同时挂到父窗口，
 * 覆盖宿主页面刷新 / 关闭标签页场景（跨域宿主仍由自身 window 兜底）。
 */
let parentBeforeUnloadWindow = null;

function onBeforeUnload(e) {
  if (!dirty.value) return;
  e.preventDefault();
  e.returnValue = '';
}

function bindParentBeforeUnload() {
  if (parentBeforeUnloadWindow || window.parent === window) return;
  try {
    if (window.parent.location.origin !== window.location.origin) return;
    parentBeforeUnloadWindow = window.parent;
    parentBeforeUnloadWindow.addEventListener('beforeunload', onBeforeUnload);
  } catch (error) {
    parentBeforeUnloadWindow = null;
  }
}

function cleanupParentBeforeUnload() {
  if (!parentBeforeUnloadWindow) return;
  try {
    parentBeforeUnloadWindow.removeEventListener('beforeunload', onBeforeUnload);
  } catch (error) {
    // iframe 已卸载或父窗口不可访问时忽略
  }
  parentBeforeUnloadWindow = null;
}

/**
 * 切到「流程配置」面板（点画布空白 / 点顶部流程名称 / 工具栏入口 / 新建流程时自动打开）。
 * 常驻侧栏没有开关，只有内容切换：切走前先对节点属性面板做一次离开校验，
 * 不通过就留在原面板，避免未填完的必填项被随手丢弃。
 * @param {boolean} keepOpen 窄屏下是否保持侧栏展开（显式入口为 true，点画布空白为 false）
 * @returns {Promise<boolean>} 是否完成了切换
 */
async function openBaseInfo(keepOpen = true) {
  if (nodeClick.value != null) {
    const ok = await propertySettingRef.value?.confirmLeave?.();
    if (ok === false) return false;
    nodeClick.value = null;
  }
  // 窄屏下侧栏是覆盖层：显式入口保持展开，点画布空白则顺手收起把画布让出来
  panelCollapsed.value = !keepOpen && isNarrowViewport();
  return true;
}

/** 流程配置有改动时点亮「未保存」（原抽屉「确定」按钮承担的动作，现在改动直接随保存提交） */
function handleBaseInfoDirty(isDirty) {
  if (isDirty) markDirty();
}

/**
 * 把右侧属性面板切到某个节点 / 连线（节点单击、边单击、检查清单定位、网关分支条件「编辑」都走这里）。
 * 切走前先对当前面板做一次离开校验，不通过则放弃切换。
 * @param {Object} model 节点 / 边 model
 */
async function showProperty(model) {
  if (!model || nodeClick.value === model) return;
  if (nodeClick.value && !(await propertySettingRef.value?.confirmLeave?.())) return;
  nodeClick.value = model;
  // 选中元素就是要配属性：窄屏下自动展开侧栏
  panelCollapsed.value = false;
  const graphData = lf.value?.getGraphData?.();
  if (graphData) {
    nodes.value = graphData.nodes;
    skips.value = graphData.edges;
  }
}

const handleOptionClick = (item) => {
  const edge = item.tooltipEdge;
  mutateMimic(edge.sourceNodeId, () => {
    if (item.kind === 'embeddedSubProcess') handleAddEmbeddedSubProcess(edge);
    else if (item.kind === 'event') addEventNode(lf.value, edge, item.properties, item.label);
    else if (item.kind === 'service') addServiceNode(lf.value, edge);
    else if (item.kind === 'gateway') addGatewayNode(lf.value, edge, item.type);
    else addBetweenNode(lf.value, edge);
  });
  tooltipVisible.value = false;
  // 移动端/平板端：新增节点后自适应画布，确保所有节点可见
  proxy.$nextTick(() => { fitViewIfMobile(); });
};

onMounted(() => {
    // 隐藏滚动条
    document.body.style.overflow = 'hidden';
    // 构建版本标记：控制台核对「加载的是哪次构建」，产物链排查用
    console.info('[warm-flow-designer] build:', typeof __BUILD_TIME__ !== 'undefined' ? __BUILD_TIME__ : 'dev');
    // 全局键盘快捷键（保存 / 撤销重做 / 删除选中）
    window.addEventListener('keydown', onGlobalKeydown);
    // 有未保存改动时拦截关闭 / 刷新（避免改完直接关标签页丢配置）
    window.addEventListener('beforeunload', onBeforeUnload);
    bindParentBeforeUnload();
    window.addEventListener('pagehide', cleanupParentBeforeUnload);
    // 标记当前处于设计器页面：供经典节点设计态语义色判断（业务侧实例进度图不受影响）
    window.__WF_FLOW_DESIGN_MODE__ = true;
    if (!appParams.value) appStore.fetchConfig();
    if (appParams.value.id) {
      definitionId.value = appParams.value.id;
    }
    onlyDesignShow.value = appParams.value.onlyDesignShow === 'true' ||
        appParams.value.onlyDesignShow === true;

    // 从 URL 参数初始化暗黑模式（统一使用 composable）
    initFromUrl();

    // 注册 postMessage 主题切换监听
    setupMessageListener();
    // 注册 postMessage 凭证桥接：父页面发送 { method: 'auth', token, ... } 注入请求头
    setupAuthListener();

    // 首次 queryDef 因 401 失败时，登录完成（Cookie 建立或宿主重新下发凭证）后可自动恢复初始化，
    // 无需整页刷新；重试保持静默避免重复弹错。
    window.addEventListener('focus', retryDefinitionLoadIfAuthWaiting);
    document.addEventListener('visibilitychange', onDefinitionVisibilityChange);
    disposeRuntimeAuthRetry = onRuntimeAuthChange(() => {
      definitionAuthSignal = true;
      if (!definitionLoadInFlight) retryDefinitionLoadIfAuthWaiting();
    });
    loadDefinitionForDesign();
})

function isDefinitionAuthError(error) {
  const status = error?.response?.status;
  return status === 401 || status === 403;
}

function retryDefinitionLoadIfAuthWaiting() {
  if (!definitionAuthWaiting) return;
  loadDefinitionForDesign({ retry: true });
}

function onDefinitionVisibilityChange() {
  if (document.visibilityState === 'visible') retryDefinitionLoadIfAuthWaiting();
}

async function loadDefinitionForDesign({ retry = false } = {}) {
  if (definitionLoadInFlight || canvasReady.value) return;
  definitionLoadInFlight = true;
  try {
    const res = await queryDef(definitionId.value, retry ? { suppressErrorMessage: true } : {});
    definitionAuthWaiting = false;
    definitionAuthSignal = false;
    applyLoadedDefinition(res);
  } catch (error) {
    if (isDefinitionAuthError(error)) {
      definitionAuthWaiting = true;
      // 通知嵌入宿主重新下发凭证；独立 Cookie 场景等待窗口重新聚焦/可见时重试
      requestAuthFromParent();
    }
  } finally {
    definitionLoadInFlight = false;
    if (definitionAuthSignal && definitionAuthWaiting) {
      definitionAuthSignal = false;
      loadDefinitionForDesign({ retry: true });
    }
  }
}

function applyLoadedDefinition(res) {
    jsonString.value = res.data;
    if (res.data.isPublish && res.data.isPublish !== 0) {
      disabled.value = true
    }
    if (appParams.value.disabled === 'true') {
        disabled.value = true
    }
    if (res.data.categoryList && res.data.categoryList.length > 0) {
      categoryList.value = res.data.categoryList;
    }
    if (res.data.formPathList && res.data.formPathList.length > 0) {
        formPathList.value = res.data.formPathList;
    }
    if (jsonString.value) {
      logicJson.value = json2LogicFlowJson(jsonString.value);
      if (!logicJson.value.nodes || logicJson.value.nodes.length === 0) {
        let initData = isClassics(logicJson.value.modelValue) ? initClassicsData: initMimicData
        // 读取本地文件/initClassicsData.json文件，并将数据转换json对象
        logicJson.value = {
          ...logicJson.value,
          ...initData
        };
      }
    }
    // 画布是唯一视图：初始加载即初始化（原由「切到流程设计」步骤触发，Tab 移除后在此补上）。
    // 放到 nextTick：流程配置表单常驻，要先让它吸收这次载入的定义信息，
    // 否则 handleModelValueUpdate 里的 getBaseInfo 会把空表单覆盖回 logicJson。
    nextTick(() => {
      handleModelValueUpdate();
      // 常驻面板：定义信息载入后刷新脏检测基准，否则一进页面就显示「未保存」
      nextTick(() => {
        proxy.$refs.baseInfoRef?.markClean?.();
        canvasReady.value = true;
      });
      // 新建流程：没有定义 id，侧栏停在流程配置并聚焦第一个必填字段
      if (!definitionId.value && !onlyDesignShow.value) {
        openBaseInfo();
        nextTick(() => proxy.$refs.baseInfoRef?.focusFirstField?.());
      }
    });
}

// 提取初始化逻辑到单独的函数
function initLogicFlow() {
  if (proxy.$refs.containerRef) {
    use();
    lf.value = new LogicFlow({
      container: proxy.$refs.containerRef,
      isSilentMode: isMimicMode() && disabled.value,
      overlapMode: isMimicMode() ? OverlapMode.STATIC : OverlapMode.DEFAULT,
      plugins: isClassics(logicJson.value.modelValue) ? [DynamicGroup] : [],
      textEdit: false,      // 是否开启文本编辑。
      // 关闭网格量化：历史数据与导入的坐标不落在 20 的倍数上（如初始数据 end 节点 x=597），
      // 量化会让新增节点落点被强行对齐到格点。精确对齐改由下面的 node:drop 磁吸保证。
      snapToGrid: false,
      // LogicFlow 默认只给 1px 容差，几乎拖不出对齐线
      snaplineEpsilon: SNAP_EPSILON,
      hideAnchors: !isClassics(logicJson.value.modelValue) || disabled.value,   // 是否隐藏节点的锚点，静默模式下默认隐藏。
      // 仅经典模式开放缩放手柄：内置子流程容器需要拖拽调整包围盒；其余经典节点模型内已置 resizable=false
      allowResize: isClassics(logicJson.value.modelValue) && !disabled.value,
      adjustNodePosition: isClassics(logicJson.value.modelValue) && !disabled.value,   // 是否允许拖动节点。
      hoverOutline: isClassics(logicJson.value.modelValue) && !disabled.value,   // 鼠标 hover 的时候是否显示节点的外框。
      nodeSelectedOutline: isClassics(logicJson.value.modelValue) && !disabled.value,    // 节点被选中时是否显示节点的外框。
      edgeSelectedOutline: isClassics(logicJson.value.modelValue) && !disabled.value,    //	边被选中时是否显示边的外框。
      grid: {
        size: 24,
        // 点阵网格默认关闭（宿主可传 showGrid=true 开启）：画布保持纯色干净，
        // 需要空间参照的场景由宿主自行决定是否打开
        visible: 'true' === appParams.value.showGrid,
        type: 'dot',
        config: {
          color: themeColors.value.gridColor,
          thickness: 1,
        },
        background: {
          backgroundColor: themeColors.value.bgPage,
        },
      },
      // 小地图：贴画布右下角（相对画布容器定位，侧栏开合后自动跟随画布宽度），显示连线便于看整体走向
      pluginsOptions: {
        miniMap: {
          width: 200,
          height: 150,
          showEdge: true,
          isShowHeader: false,
          isShowCloseIcon: false,
          rightPosition: 16,
          bottomPosition: 16,
        },
      },
      keyboard: isClassics(logicJson.value.modelValue) && !disabled.value ? {
        enabled: true,
        shortcuts: [
          {
            // Mac 主键盘的删除键是 Backspace，只绑 delete 会导致 Mac 上按删除键没反应
            keys: ["delete", "backspace"],
            callback: () => {
              const elements = lf.value.getSelectElements(true);
              const nodeIds = elements.nodes.map((node) => node.id);
              lf.value.clearSelectElements();
              elements.edges.forEach((edge) => lf.value.deleteEdge(edge.id));
              nodeIds.forEach((id) => deleteClassicNode(id));
            },
          },
        ],
      } : {},
    });
    lf.value.setTheme({
      snapline: {
        stroke: themeColors.value.snaplineStroke,
        strokeWidth: 2,
      },
      nodeText: {
        color: themeColors.value.nodeTextColor,
        fill: themeColors.value.nodeTextFill,
        fontSize: 13,
        fontWeight: 500,
      },
      edgeText: {
        fontSize: 13,
        strokeWidth: 1,
        background: {
          fill: themeColors.value.edgeTextBg,
        },
      },
      // 选中/悬浮的包围框：默认是黑色虚线，改成柔和蓝实线（贴近基础信息页 chroma 与 Mac 风格）
      outline: {
        stroke: 'rgba(64, 158, 255, 0.7)',
        strokeWidth: 1,
        strokeDasharray: '',
        hover: {
          stroke: 'rgba(64, 158, 255, 0.35)',
        },
      },
    });

    register();
    classicGroups = isClassics(logicJson.value.modelValue)
      ? installScopedDynamicGroup(lf.value, {
          getConfig: () => logicJson.value.defConfig,
          setConfig: value => { logicJson.value.defConfig = value; },
          warn: message => proxy.$modal.msgWarning(message),
          alignDroppedNodes: ids => {
            ids.forEach(id => {
              const model = lf.value.getNodeModelById(id);
              if (!model || model.isGroup || model.properties.scopeNodeCode) return;
              const magnet = getMagnetPosition(lf.value, id);
              if (magnet) lf.value.graphModel.moveNode2Coordinate(id, magnet.x, magnet.y);
            });
          }
        })
      : null;
    initMenu()
    initEvent();
    // 画布触摸事件桥接：LogicFlow v2 不支持原生 touch 事件，
    // 将触摸事件转换为鼠标事件以支持手机/平板端拖动画布
    initTouchEventBridge();
    if (logicJson.value) {
      if (isClassics(logicJson.value.modelValue)) {

        // 经典节点尺寸由注册元素决定，清掉模式转换残留的仿钉钉尺寸（否则审批卡会保持 260x76），
        // 并把仿钉钉居中文本的网关标签回正到菱形下方
        normalizeClassicNodes(logicJson.value.nodes);
        applyClassicLayoutsBeforeRender(logicJson.value.nodes);
        lf.value.render(logicJson.value);
        // 标签坐标可能来自上一个布局（模式转换 / 保存回写），压在节点上时回退到连线默认位置
        resetEdgeTextPositions(lf.value);
        // 按 def_config.subProcessLayouts 恢复折叠态（隐藏内部子树、显示 160×88 汇总卡）
        restoreCollapsedFromConfig();
        refreshClassicContainerMeta();
        syncAllNodeContextMenus();
        // 渲染后刷新画布节点计数（空态引导依赖）
        updateCanvasNodeCount();
        nextTick(() => {
          syncBoundaryAttachmentLinks();
        });
      } else {
        drawMimic(cloneJson(logicJson.value), true);
        resetHistory(lf.value);
      }
      // 打开即自适应显示全部节点（所有端）
      fitViewAll();
    }
    // 重新初始化画布（切换设计器模型 / 重载）后复位画布辅助状态：插件实例是新建的，
    // 框选模式必须复位（否则空白拖拽会一直让给拉框），小地图按开关恢复
    selectionMode.value = false;
    if (minimapVisible.value && lf.value?.extension?.miniMap) {
      lf.value.extension.miniMap.show();
    }
    // 初始化完成后，如果当前是暗黑模式，显式应用一次主题（解决 URL 参数初始化时序问题）
    if (isDark.value && lf.value) {
      applyDarkTheme(lf.value, true);
    }
    // 真机修复：延迟触发一次 resize 确保 SVG 画布正确渲染尺寸
    // 移动端 v-show 切换后容器可能还未完成布局计算
    scheduleMobileResize();

    // LogicFlow 完全初始化后，再显示自定义拖拽侧边栏（避免 DOM 操作冲突）
    if (isClassics(logicJson.value.modelValue)) {
      sidebarVisible.value = true;
    }

    // 初始化期间的内部整理（标签位置回正、按新模型重算折点、适配视图）也会进历史栈，
    // 但它们不是用户的编辑内容：屏蔽掉并复位，避免刚打开就显示「未保存」
    suppressDirty();
    dirty.value = false;
  }
}

/**
 * 延迟触发 LogicFlow resize + fitView（所有端）
 * 覆盖移动端真机 / v-show 切换 / iframe 嵌入等容器尺寸延迟场景
 */
function scheduleMobileResize() {
  const doFit = () => {
    if (lf.value && lf.value.resize) {
      lf.value.resize();
      // resize 后自适应显示全部节点（所有端，覆盖布局/iframe 时序）
      requestAnimationFrame(fitViewAll);
    }
  };
  // 多重延迟策略覆盖各种场景：移动端/v-show切换/iframe嵌入
  setTimeout(doFit, 50);
  setTimeout(doFit, 150);
  setTimeout(doFit, 300);
  setTimeout(doFit, 600);
  // 最后一次保底（覆盖极端慢速场景如低端手机首次加载）
  setTimeout(doFit, 1000);
}

watch(isDark, (v) => {
  if (!lf.value) {
    return;
  }
  applyDarkTheme(lf.value, v);
});

/** 组件卸载时清理 message 监听 */
onUnmounted(() => {
  // 画布辅助插件的资源要显式释放：框选在 document 上挂了 pointermove/pointerup，
  // 小地图持有第二个 LogicFlow 实例
  lf.value?.extension?.selectionSelect?.closeSelectionSelect();
  lf.value?.extension?.miniMap?.hide();
  cleanupMessageListener();
  cleanupAuthListener();
  disposeRuntimeAuthRetry?.();
  disposeRuntimeAuthRetry = null;
  window.removeEventListener('focus', retryDefinitionLoadIfAuthWaiting);
  document.removeEventListener('visibilitychange', onDefinitionVisibilityChange);
  clearTimeout(_panelResizeTimer);
  window.removeEventListener('resize', handleMobileResize);
  window.removeEventListener('resize', onViewportResize);
  window.removeEventListener('keydown', onGlobalKeydown);
  window.removeEventListener('beforeunload', onBeforeUnload);
  window.removeEventListener('pagehide', cleanupParentBeforeUnload);
  cleanupParentBeforeUnload();
  // 离开设计器页面，复位设计态标记
  window.__WF_FLOW_DESIGN_MODE__ = false;
});

// 监听窗口变化，真机旋转屏幕时重绘（带防抖 + 尺寸变化过滤）
let _resizeTimer = null;
let _lastCanvasSize = { w: 0, h: 0 };
function handleMobileResize() {
  clearTimeout(_resizeTimer);
  _resizeTimer = setTimeout(() => {
    const container = proxy.$refs.containerRef;
    if (!container || !lf.value?.resize) return;
    const w = container.clientWidth;
    const h = container.clientHeight;
    // 容器尺寸无显著变化（<5px 容差）则跳过，过滤掉 overlay 等导致的微调
    if (Math.abs(w - _lastCanvasSize.w) < 5 && Math.abs(h - _lastCanvasSize.h) < 5 && _lastCanvasSize.w > 0) return;
    _lastCanvasSize = { w, h };
    lf.value.resize();
  }, 300); // 提高到 300ms 确保布局稳定后再判断
}
window.addEventListener('resize', handleMobileResize);

/**
 * 自定义拖拽面板：监听子组件 dragInNode 事件，调用 lf.dnd.startDrag
 */
function handleDragInNode(type, properties = {}, text) {
  if (lf.value) {
    lf.value.dnd.startDrag({
      text,
      type,
      properties,
    })
  }
}

function getBaseInfo() {
  if (onlyDesignShow.value) {
    return
  }
  // 非嵌入模式下流程配置表单常驻，直接取当前值即可
  const baseInfoComp = proxy.$refs.baseInfoRef;
  if (!baseInfoComp) {
    return
  }
  const baseInfoData = baseInfoComp.getFormData();
  logicJson.value = {
    ...logicJson.value,
    ...baseInfoData
  };
}

function handleFlowNameUpdate(newName) {
  logicJson.value.flowName = newName; // 更新父组件中的流程名称
  markDirty();
}

function handleModelValueUpdate() {
  // 原设计器模型
  const modeOrg = logicJson.value.modelValue;
  // 切换前按旧模型收口全量图：getBaseInfo 会先把 logicJson.modelValue 更新为新模型，
  const fullGraphBeforeSwitch = lf.value ? collectFullGraphData() : null;
  // 获取基础信息
  getBaseInfo();
  const modeNew = logicJson.value.modelValue;

  // 首次初始化（画布还没建）
  if (!lf.value) {
    sidebarVisible.value = false;
    nextTick(() => {
      try {
        if (!jsonString.value.nodeList || jsonString.value.nodeList.length === 0) {
          // 读取本地文件/initData.json文件，并将数据转换json对象
          let initData = isClassics(logicJson.value.modelValue) ? initClassicsData : initMimicData;
          logicJson.value = {
            ...logicJson.value,
            ...initData
          };
        }
        initLogicFlow();
      } catch (e) {
        console.error('[wf-designer] 首次初始化异常:', e);
      }
    });
    return;
  }

  // 模型没变（普通联动），无需重建
  if (modeOrg === modeNew) return;

  // 模型切换重建（原工具栏 switchModel 链路，现由流程配置面板的单选触发）：
  // 先取画布最新节点/连线（否则本次新增会被丢弃、拖过的坐标回退），
  // 丢弃旧模型折点，切仿钉钉时按上下结构重排，再按新模式注册元素重建画布
  try {
    // 统一走全量图：仿钉钉处于子画布时也绝不丢外层节点
    const fullGraph = fullGraphBeforeSwitch || collectFullGraphData();
    logicJson.value = {
      ...logicJson.value,
      nodes: fullGraph.nodes,
      edges: fullGraph.edges
    };
    clearEdgePoints(logicJson.value.edges);
    if (isClassics(modeNew)) {
      // 自底向上把内层子图撑进父容器包围盒，再参与外层横排；保留已有折叠标记
      const previousLayouts = readSubProcessLayouts(logicJson.value.defConfig);
      const { layouts } = relayoutToClassicScoped(logicJson.value.nodes, logicJson.value.edges);
      const mergedLayouts = {};
      Object.keys(layouts).forEach(code => {
        mergedLayouts[code] = {
          ...(previousLayouts[code]?.collapsed ? { collapsed: true } : {}),
          ...layouts[code]
        };
      });
      Object.keys(previousLayouts).forEach(code => {
        if (previousLayouts[code]?.collapsed && !mergedLayouts[code]) {
          mergedLayouts[code] = { ...previousLayouts[code] };
        }
      });
      logicJson.value.defConfig = mergeDefConfig(logicJson.value.defConfig, {
        subProcessLayouts: Object.keys(mergedLayouts).length ? mergedLayouts : undefined
      });

    }
  } catch (e) {
    console.error('[model-switch] 同步段失败:', e);
    return;
  }
  sidebarVisible.value = false;
  nextTick(() => {
    try {
      initLogicFlow();
      if (lf.value) {
        // 重建后按「目标模型的节点尺寸」重算全部折点：只换 modelValue 会让旧折点脱开节点
        if (!isMimicMode()) updateEdges(lf.value);
        // 连线已按新模型重建，标签坐标按新几何全部重算
        resetEdgeTextPositions(lf.value, true);
        // 切回经典：节点还带着仿钉钉的竖排坐标，按经典左 → 右重排一次（等价于点一次「一键整理」），
        // 否则会出现「经典模式却是上下结构」，之后的一键整理也会顺着竖排走。
        // 必须放在 updateEdges / resetEdgeTextPositions 之后：它们会重建全部连线折点并把标签
        // 重置回连线中段，若先整理会被覆盖，导致「节点已横排、连线标签却还是乱的」。
        if (isClassics(logicJson.value.modelValue)) {
          applyAutoLayout();
          syncAllNodeContextMenus();
        }
        // 转换是整体重建，把转换后的状态设为新的撤销基准
        resetHistory(lf.value);
        // 整体重建后刷新节点计数（空态引导依赖）
        updateCanvasNodeCount();
        // 模型切换是画布内容的整体变更，标记为未保存（initLogicFlow 刚执行 suppressDirty，需直接点亮）
        dirty.value = true;
      }
    } catch (e) {
      console.error('[model-switch] 重建失败:', e);
    }
  });
}

/** 当前是否经典模式（供其它逻辑判断模型方向） */
const isClassicsModel = computed(() => isClassics(logicJson.value?.modelValue));

/** 画布内是否切换过设计器模型：嵌入模式下保存时据此单独回写 model_value */
const modelValueDirty = ref(false);

/**
 * 嵌入模式下的最小定义载荷：只回写设计器模型，不携带宿主管理的其它定义字段。
 * flowCode 必须保留，否则 checkFlowLegal 会以「流程flowCode为空」拒绝保存。
 */
function modelValuePayload(json) {
  return {
    id: json.id,
    flowCode: json.flowCode,
    modelValue: json.modelValue,
    nodeList: json.nodeList
  };
}

async function saveJsonModel() {
  if (simulationSessionActive.value) return;
  const loadingInstance = ElLoading.service(({fullscreen: true, text: "保存中，请稍等"}))
  // 保存前复用离开校验：字段错误（含组签配置）未修正时不得绕过节点面板直接提交
  if (nodeClick.value && !(await propertySettingRef.value?.confirmLeave?.())) {
    loadingInstance.close();
    return;
  }
  if (!onlyDesignShow.value) {
    // 常驻面板：BaseInfo 已挂载即当前值，校验失败直接切回流程配置就近改错
    const baseInfoComp = proxy.$refs.baseInfoRef;
    if (baseInfoComp) {
      let validate = await baseInfoComp.validate();
      if (!validate) {
        loadingInstance.close();
        nodeClick.value = null;
        panelCollapsed.value = false;
        proxy.$modal.msgWarning("请先完善流程配置中标红项");
        return;
      }
    }
  }
  // 画布结构检查：把必然导致发布失败 / 流程跑不下去的问题先挑出来（标红 + 清单 + 定位）
  if (runFlowCheck().length > 0) {
    loadingInstance.close();
    return;
  }
  getBaseInfo();

  if (lf.value) {
    const graphData = collectFullGraphData()
    logicJson.value['nodes'] = graphData['nodes']
    logicJson.value['edges'] = graphData['edges']
  }
  logicJson.value['id'] = definitionId.value

  let jsonString;
  try {
    jsonString = logicFlowJsonToWarmFlow(logicJson.value);
  } catch (err) {
    console.error('[wf-designer] 保存数据序列化失败:', err);
    loadingInstance.close();
    proxy.$modal?.msgError?.('保存失败：' + (err?.message || '数据转换异常'));
    return;
  }
  // 嵌入模式下定义元数据由宿主管理，只有画布内切换过模型时才以最小载荷回写 model_value
  const writeModelValue = onlyDesignShow.value && modelValueDirty.value && !!logicJson.value['id'];
  if (writeModelValue) {
    jsonString = modelValuePayload(JSON.parse(jsonString));
  }
  saveJson(jsonString, onlyDesignShow.value && !writeModelValue).then(response => {
    if (response.code === 200) {
      proxy.$modal.msgSuccess("保存成功");
      // 保存成功即视为已落库：清掉画布上的校验标记并复位「未保存」状态
      // （清标记本身会进历史栈，用短窗口屏蔽，避免小圆点又被点亮）
      suppressDirty();
      clearCheckErrors();
      checkDialogVisible.value = false;
      dirty.value = false;
      // 延迟500ms后关闭页面
        setTimeout(() => {
            close()
        }, 500)
    }
  }).catch(error => {
    const message = error?.response?.data?.message || error?.message || '网络异常';
    proxy.$modal?.msgError?.('保存失败：' + message);
  }).finally(() => {
    nextTick(() => {
      loadingInstance.close();
    });
  });
}

/**
 * 移动端触摸事件桥接：确保手机/平板上 LogicFlow 节点/边的点击、拖拽正常工作
 *
 * 核心问题：
 * LogicFlow v2 内部使用 mousedown/mousemove/mouseup + click/dblclick 事件，
 * 移动端浏览器不会自动将 touch 事件转换为 mouse 事件（除非设置了兼容模式）。
 *
 * 解决方案：
 * 使用统一的 Pointer Events API（pointerdown/pointermove/pointerup），
 * 它能同时覆盖鼠标、触摸、触控笔三种输入方式，
 * 并且自动映射为浏览器原生的 mousedown/mousemove/mouseup/click 事件链。
 */
function initTouchEventBridge() {
  const container = proxy.$refs.containerRef;
  if (!container) return;

  // 对容器及其所有后代元素启用 pointer-events 全局拦截
  // 这确保所有触摸输入都能正确转换为 mouse/click 事件
  setupPointerEventCapture(container);

  // 同时绑定到 canvas-overlay（确保画布拖拽也正常）
  const canvasOverlay = container.querySelector('.lf-canvas-overlay');
  if (canvasOverlay) {
    setupPointerEventCapture(canvasOverlay, { forDrag: true });
  } else {
    // 如果 CanvasOverlay 还未渲染，延迟绑定
    const observer = new MutationObserver(() => {
      const overlay = container.querySelector('.lf-canvas-overlay');
      if (overlay) {
        setupPointerEventCapture(overlay, { forDrag: true });
        observer.disconnect();
      }
    });
    observer.observe(container, { childList: true, subtree: true });
  }
}

/**
 * 使用 Pointer Events API 建立移动端触摸→鼠标事件的完整桥接
 *
 * Pointer Events 是 W3C 标准，现代浏览器均支持：
 * - pointerdown → 自动触发 mousedown（含 touches[0] 坐标）
 * - pointermove → 自动触发 mousemove
 * - pointerup   → 自动触发 mouseup + click
 * - pointercancel → 自动触发 mouseup（中断场景）
 *
 * 我们在此基础上额外补充：
 * 1. 阻止浏览器的默认手势行为（滚动/缩放）
 * 2. 长按模拟 contextmenu 右键菜单
 * 3. 双击检测并分发 dblclick
 *
 * @param {Element} el 目标 DOM 元素
 * @param {Object} options 配置项
 */
function setupPointerEventCapture(el) {
  // --- 双击检测状态 ---
  let tapCount = 0;
  let lastTapTime = 0;
  let doubleTapTimer = null;
  const DOUBLE_TAP_GAP = 350;

  // --- 长按右键菜单状态 ---
  let longPressTimer = null;
  let isLongPressFired = false;

  // --- 拖动检测 ---
  let startX = 0, startY = 0;
  let isDragging = false;
  let lastMoveX = 0, lastMoveY = 0;

  /**
   * 统一获取坐标参数（用于构造 MouseEvent）
   */
  function getEventOpts(pointerEvent) {
    return {
      clientX: pointerEvent.clientX,
      clientY: pointerEvent.clientY,
      button: 0,
      bubbles: true,
      cancelable: true,
      view: window,
    };
  }

  // ========== pointerdown ==========
  el.addEventListener('pointerdown', (e) => {
    // 只处理主指针（手指/鼠标左键/触控笔）
    if (e.pointerType === 'mouse' && e.button !== 0) return;

    startX = e.clientX;
    startY = e.clientY;
    lastMoveX = e.clientX;
    lastMoveY = e.clientY;
    isDragging = false;
    isLongPressFired = false;

    // 仅对触摸事件阻止浏览器默认手势（滚动/缩放/选择）
    // 鼠标事件不干预，让 LogicFlow 正常处理拖拽/双击
    if (e.pointerType === 'touch') {
      e.preventDefault();
      // 主动分发一次 mousedown 确保 LogicFlow 收到
      el.dispatchEvent(new MouseEvent('mousedown', getEventOpts(e)));
    }

    // 启动长按计时器（500ms 无显著移动则视为右键菜单，仅触摸有效）
    longPressTimer = setTimeout(() => {
      if (isDragging) return; // 已在拖动，取消长按
      isLongPressFired = true;
      el.dispatchEvent(new MouseEvent('contextmenu', getEventOpts(e)));
    }, 500);
  }, { passive: false });

  // ========== pointermove ==========
  el.addEventListener('pointermove', (e) => {
    const dx = Math.abs(e.clientX - startX);
    const dy = Math.abs(e.clientY - startY);

    if (!isDragging && (dx > 5 || dy > 5)) {
      // 首次超过阈值：进入拖动模式
      isDragging = true;
      if (longPressTimer) {
        clearTimeout(longPressTimer);
        longPressTimer = null;
      }
    }

    if (isDragging && e.pointerType === 'touch') {
      // 触摸拖动中：持续分发 mousemove 给 LogicFlow
      e.preventDefault();
      el.dispatchEvent(new MouseEvent('mousemove', getEventOpts(e)));
      lastMoveX = e.clientX;
      lastMoveY = e.clientY;
    } else if (e.pointerType === 'touch') {
      // 触摸微移动：阻止默认滚动行为
      e.preventDefault();
    }
  }, { passive: false });

  // ========== pointerup / pointercancel ==========
  function handlePointerEnd(e) {
    // 清理长按计时器
    if (longPressTimer) {
      clearTimeout(longPressTimer);
      longPressTimer = null;
    }

    // 拖动结束：分发 mouseup 给 LogicFlow 完成拖拽链路
    if (isDragging && e.pointerType === 'touch') {
      el.dispatchEvent(new MouseEvent('mouseup', getEventOpts(e)));
      resetTapState();
      isDragging = false;
      return;
    }

    // 长按已触发（右键菜单），不再处理 click/dblclick
    if (isLongPressFired) {
      resetTapState();
      return;
    }

    // ---- 点击/双击检测（仅非拖动） ----
    const now = Date.now();
    tapCount++;

    if (tapCount === 1) {
      // 第一次点击：立即触发 click
      lastTapTime = now;
      el.dispatchEvent(new MouseEvent('click', getEventOpts(e)));

      // 设置双击等待窗口
      doubleTapTimer = setTimeout(() => {
        tapCount = 0;
        doubleTapTimer = null;
      }, DOUBLE_TAP_GAP);

    } else if (tapCount >= 2 && (now - lastTapTime < DOUBLE_TAP_GAP)) {
      // 第二次快速点击：触发 dblclick
      if (doubleTapTimer) {
        clearTimeout(doubleTapTimer);
        doubleTapTimer = null;
      }
      tapCount = 0;
      el.dispatchEvent(new MouseEvent('dblclick', getEventOpts(e)));
    } else {
      // 超出双击间隔，重新开始计数
      tapCount = 1;
      lastTapTime = now;
      el.dispatchEvent(new MouseEvent('click', getEventOpts(e)));

      doubleTapTimer = setTimeout(() => {
        tapCount = 0;
        doubleTapTimer = null;
      }, DOUBLE_TAP_GAP);
    }
  }

  el.addEventListener('pointerup', handlePointerEnd);
  el.addEventListener('pointercancel', (e) => {
    // 中断：如果正在拖动需要补发 mouseup
    if (isDragging && e.pointerType === 'touch') {
      el.dispatchEvent(new MouseEvent('mouseup', getEventOpts(e)));
      isDragging = false;
    }
    if (longPressTimer) {
      clearTimeout(longPressTimer);
      longPressTimer = null;
    }
    resetTapState();
  });

  function resetTapState() {
    if (doubleTapTimer) {
      clearTimeout(doubleTapTimer);
      doubleTapTimer = null;
    }
    tapCount = 0;
  }
}

// 经典模式节点右键菜单的基础项（删除 / 编辑文本 / 复制）；中间节点在此之上追加角色转换项
let classicNodeMenuItems = []

/** 经典模式中间节点的角色转换菜单项：容器可转回普通审批，普通节点可转为内置子流程 */
function nodeConversionMenuItems(model) {
  if (!isClassics(logicJson.value?.modelValue)) return []
  if (!model || model.type !== 'between') return []
  if (hasEmbeddedConfig(model)) {
    return [{
      text: '转为普通审批',
      callback: (node) => { convertEmbeddedToApproval(node?.id || model.id); },
    }]
  }
  if (model.properties?.eventType) return []
  return [{
    text: '转为内置子流程',
    callback: (node) => { convertApprovalToEmbedded(node?.id || model.id); },
  }]
}

/**
 * 给节点模型挂上专属右键菜单：LogicFlow Menu 扩展优先读取 model.menu，
 * 用它可以按节点当前角色（普通审批 / 内置容器 / 事件）显示不同的转换项。
 */
function syncNodeContextMenu(model) {
  if (!isClassics(logicJson.value?.modelValue)) return
  if (!model || model.type !== 'between') return
  model.menu = [...classicNodeMenuItems, ...nodeConversionMenuItems(model)]
}

function syncAllNodeContextMenus() {
  if (!lf.value?.graphModel?.nodes) return
  lf.value.graphModel.nodes.forEach(syncNodeContextMenu)
}

/**
 * 初始化菜单
 */
function initMenu() {
  // 跳转类型（PASS 通过 / REJECT 退回）随画线方向自动推导（见 edge:add），用户极少手改，
  // 不值得为它单独开一个边属性面板，统一收进边的右键菜单；
  // 经典模式内置「删除 / 编辑文本」，用 addMenuConfig 追加；仿钉钉模式菜单为空，直接设置。
  const edgeTypeMenu = [
    { text: '设为退回线', callback: (edge) => setEdgeSkipType(edge, 'REJECT') },
    { text: '设为通过线', callback: (edge) => setEdgeSkipType(edge, 'PASS') },
  ];
  if (isClassics(logicJson.value.modelValue)) {
    classicNodeMenuItems = [
      { text: '删除', callback: (node) => { deleteClassicNode(node.id); } },
      { text: '编辑文本', callback: (node) => { lf.value.graphModel.editText(node.id); } },
      { text: '复制', callback: (node) => { handleClassicCopyNode(node.id); } },
    ];
    const classicEdgeMenu = [
      { text: '删除', callback: (edge) => { lf.value.deleteEdge(edge.id); } },
      { text: '编辑文本', callback: (edge) => { lf.value.graphModel.editText(edge.id); } },
      ...edgeTypeMenu,
    ];
    const classicSelectionMenu = [
      {
        text: '删除',
        callback: (elements) => {
          const nodes = elements?.nodes || [];
          const edges = elements?.edges || [];
          lf.value.clearSelectElements();
          edges.forEach((edge) => {
            if (lf.value.getEdgeModelById(edge.id)) lf.value.deleteEdge(edge.id);
          });
          nodes.forEach((node) => deleteClassicNode(node.id));
        },
      },
    ];
    lf.value.extension.menu.setMenuConfig({
      nodeMenu: classicNodeMenuItems,
      edgeMenu: classicEdgeMenu,
      selectionMenu: classicSelectionMenu,
    });
  } else {
    classicNodeMenuItems = [];
    // 为菜单追加选项（必须在 lf.render() 之前设置）
    lf.value.extension.menu.setMenuConfig({
      nodeMenu: [],
      edgeMenu: edgeTypeMenu,
    });
  }
  syncAllNodeContextMenus();
}

/**
 * 设置边的跳转类型（PASS 通过 / REJECT 退回）
 *
 * <p>跳转类型决定引擎驳回时走哪条线，默认按画线方向自动推导，右键菜单只用于自动推导
 * 不符合预期时的手动纠正（如跨分支退回）。设计态连线不区分这两种类型，改完给一次提示，
 * 避免用户看不出是否生效。</p>
 *
 * @param {Object} edge     右键菜单回传的边数据
 * @param {string} skipType PASS / REJECT
 */
function setEdgeSkipType(edge, skipType) {
  const edgeModel = lf.value.getEdgeModelById(edge.id);
  if (!edgeModel || edgeModel.properties.skipType === skipType) {
    return;
  }
  lf.value.setProperties(edge.id, { skipType });
  propertySettingRef.value?.syncPanelGraph?.();
  proxy.$modal.msgSuccess(skipType === 'REJECT' ? '已设为退回线' : '已设为通过线');
}

/**
 * 注册自定义节点和边
 */
function register() {
  if (isClassics(logicJson.value.modelValue)) {
    lf.value.register(StartC);
    lf.value.register(BetweenC);
    lf.value.register(ServiceC);
    lf.value.register(SerialC);
    lf.value.register(ParallelC);
    lf.value.register(InclusiveC);
    lf.value.register(EndC);
    lf.value.register(SkipC);
  } else {
    lf.value.register(StartM);
    lf.value.register(BetweenM);
    lf.value.register(ServiceM);
    lf.value.register(SerialM);
    lf.value.register(ParallelM);
    lf.value.register(InclusiveM);
    lf.value.register(EndM);
    lf.value.register(SkipM);
  }
}

/**
 * 添加扩展
 */
function use() {
  // 只有经典模式才有拖拽面板（已使用自定义 DiagramSidebar 替代内置 DndPanel）
  if (isClassics(logicJson.value.modelValue)) {
    LogicFlow.use(InsertNodeInPolyline)
  }
  LogicFlow.use(Menu);
  LogicFlow.use(Snapshot);
  // 画布辅助扩展：只注册不激活——框选要显式 openSelectionSelect()，小地图要显式 show()
  LogicFlow.use(SelectionSelect);
  LogicFlow.use(MiniMap);
}
/**
 * 经典模式节点属性变化：
 * - 内置容器失去 embeddedSubProcess 配置（转为普通节点 / 事件节点）时清理折叠隐藏子树与布局记录
 * - 容器获得 / 更新配置时刷新成员计数
 */
function handleClassicNodePropertiesChange(args) {
  if (!lf.value || !isClassics(logicJson.value?.modelValue)) return;
  const id = args?.id || args?.data?.id;
  if (!id) return;
  const model = lf.value.getNodeModelById(id);
  if (!model) return;
  if (!hasEmbeddedConfig(model)) {
    const validContainerCodes = collectFullGraphData().nodes.filter(hasEmbeddedConfig).map(node => node.id);
    logicJson.value.defConfig = pruneSubProcessLayouts(logicJson.value.defConfig, validContainerCodes);
  }
  classicGroups?.syncMembership();
  refreshClassicContainerMeta();
}

function initEvent() {
  const { eventCenter } = lf.value.graphModel

  // 历史栈变化：统一驱动「未保存」标记与撤销 / 重做按钮可用性。
  // 画布上的一切编辑（增删节点、连线、改属性）都会进历史栈，不必在各处逐一埋 dirty。
  eventCenter.on('history:change', (args) => {
    if (disabled.value) return
    canUndo.value = !!args?.data?.undoAble
    canRedo.value = !!args?.data?.redoAble
    markDirty()
    scheduleBoundaryAttachmentSync()
  })

  if (!isClassics(logicJson.value.modelValue)) {
    // 更新节点名称
    eventCenter.on('update:nodeName', (data) => {
      lf.value.updateText(data.id, data.nodeName)
      lf.value.setProperties(data.id, {
        nodeName: data.nodeName
      })
    })

    // 网关节点单击事件：仿钉钉模式点网关 = 打开「加节点」菜单，属性面板不跟着切（沿用原行为）
    eventCenter.on('node:click', (args) => {
      if (handleSimulationNodeClick(args.data.id)) return;
      if (isGateWay(args.data.type)) {
        mutateMimic(args.data.id, () => gatewayAddNode(lf.value, args.data));
      }
    })

    eventCenter.on('edit:node', (args) => {
      if (args.click && !simulationSessionActive.value) {
        showProperty(lf.value.getNodeModelById(args.id))
      }
    })

    // 单击边
    eventCenter.on('show:EdgeSetting', (args) => {
      if (simulationSessionActive.value) return;
      const edgeModel = lf.value.getEdgeModelById(args.id)
      const nodeModel = lf.value.getNodeModelById(edgeModel.sourceNodeId);
      // 属性面板只留给网关出线：只有那里有「跳转名称 + 跳转条件」这类真配置量。
      // 非网关出线只剩「跳转类型」，且已按画线方向自动推导，改类型走边的右键菜单。
      if (!['serial', 'inclusive'].includes(nodeModel['type'])) {
        return;
      }
      skipConditionShow.value = true
      showProperty(edgeModel)
    });

    // 鼠标进入边
    eventCenter.on('show:EdgeTooltip', (args) => {
      if (disabled.value || simulationSessionActive.value) return;
      tooltipVisible.value = true;
      tooltipPosition.value = { x: args.e.clientX, y: args.e.clientY };
      tooltipEdge.value = lf.value.getEdgeModelById(args.id)
    });
    // 鼠标离开边
    eventCenter.on('hide:EdgeTooltip', () => {
      tooltipVisible.value = false;
    });
    // 删除节点事件：内置容器整树删除（二次确认、可撤销）
    eventCenter.on('delete:node', (args) => {
      handleMimicDeleteNode(args.id)
    })
  } else {
    // 拖动结束后 LogicFlow 还会补发一次 node:click，会顺手把右侧属性面板切过去。
    // 用时间窗口而不是布尔标记：拖到画布外没补发 click 时，不会把下一次正常单击也吞掉。
    let lastDragEndAt = 0

    // 跨 scope 校验与磁吸由同一个适配事务完成；页面只防止拖放后的补发单击。
    eventCenter.on('node:drop', () => {
      lastDragEndAt = Date.now();
    });

    // 中间节点单击事件
    eventCenter.on('node:click', (args) => {
      if (Date.now() - lastDragEndAt < 250) {
        return
      }
      if (handleSimulationNodeClick(args.data.id)) return;
      showProperty(args.data)
    })

    // 边单击（事件名里的空格会被 EventCenter 自动 trim）
    eventCenter.on('edge:click', (args) => {
      if (simulationSessionActive.value) return;
      const nodeModel = lf.value.getNodeModelById(args.data.sourceNodeId);
      // 同仿钉钉模式：属性面板只给网关出线，非网关出线的跳转类型走右键菜单
      if (!['serial', 'inclusive'].includes(nodeModel['type'])) {
        return;
      }
      skipConditionShow.value = true
      showProperty(args.data)
    })
  }

  // 内置子流程折叠 / 展开切换（经典模式 SVG 按钮与节点事件）
  eventCenter.on('embedded:toggle-collapse', (args) => {
    const id = args?.id || args?.data?.id
    if (!isMimicMode()) return toggleClassicCollapse(id)
    if (simulationSessionActive.value || !id) return
    if (disabled.value) {
      // 预览只切换本地视图，不修改定义配置。
      const graph = collectFullGraphData()
      const folded = new Set(graph.nodes.filter(n => n.properties?._collapsed).map(n => n.id))
      if (!folded.delete(id)) folded.add(id)
      renderMimicGraph(lf.value, graph, folded)
      nextTick(syncBoundaryAttachmentLinks)
      return
    }
    const collapsed = !readSubProcessLayouts(logicJson.value.defConfig)[id]?.collapsed
    logicJson.value.defConfig = updateSubProcessLayout(logicJson.value.defConfig, id, { collapsed })
    drawMimic()
    dirty.value = true
  })

  // 属性变化：容器失去 / 获得子流程配置时同步折叠隐藏快照与布局记录
  eventCenter.on('node:properties-change', (args) => {
    if (isClassics(logicJson.value?.modelValue)) {
      handleClassicNodePropertiesChange(args)
      return
    }
    if (!args.keys?.includes('nodeConfig')) return
    const before = hasEmbeddedConfig({ properties: args.preProperties })
    const after = hasEmbeddedConfig(lf.value.getNodeModelById(args.id))
    if (before === after) return
    if (!after) {
      const validContainerCodes = collectFullGraphData().nodes.filter(hasEmbeddedConfig).map(node => node.id)
      logicJson.value.defConfig = pruneSubProcessLayouts(logicJson.value.defConfig, validContainerCodes)
    }
    nextTick(() => { if (lf.value && isMimicMode()) drawMimic() })
  })

  eventCenter.on('edge:add', (args) => {
    const edgeModel = lf.value.getEdgeModelById(args.data.id);
    if (isMimicMode() && edgeModel?.properties?.skipType) return;
    if (edgeModel?.virtual || lf.value.graphModel._wfCreatingVirtualEdge) return;
    let graphData = lf.value.getGraphData()
    const previousNodes = getPreviousNodes(graphData['nodes'], graphData['edges'], args.data.sourceNodeId);
    lf.value.changeEdgeType(args.data.id, 'skip')
    // 修改边类型
    lf.value.setProperties(args.data.id, {
      skipType: previousNodes.some(node => node.id === args.data.targetNodeId) ? 'REJECT' : 'PASS'
    })
  })

  // 内置子流程拖入（左侧拖拽面板 / 连线插入）：统一工厂完成配置、作用域判定与内部节点生成
  eventCenter.on('node:add,node:dnd-add', (args) => {
    const data = args?.data || args
    const properties = data?.properties || {}
    if (!properties._embeddedPending) return
    const id = data?.id
    const model = id ? lf.value.getNodeModelById(id) : null
    if (!model) return
    suppressDirty()
    // 作用域：经典模式由 DynamicGroup 适配器按落点写入；仿钉钉模式按几何包围盒补判
    let scopeNodeCode = scopeOfNode(model)
    if (!scopeNodeCode) {
      const enclosing = findEnclosingContainer(collectFullGraphData().nodes, { x: model.x, y: model.y }, id)
      scopeNodeCode = enclosing?.id || ''
    }
    if (scopeNodeCode && new Set(collapsedContainerIds(logicJson.value.defConfig)).has(scopeNodeCode)) {
      lf.value.deleteNode(id)
      proxy.$modal.msgWarning('折叠的内置子流程不能新增节点，请先展开')
      return
    }
    const created = configureEmbeddedContainer(lf.value, id, { scopeNodeCode })
    if (!created.ok) {
      lf.value.deleteNode(id)
      proxy.$modal.msgWarning(created.message || '无法创建内置子流程')
      return
    }
    lf.value.setProperties(id, { _embeddedPending: false })
    if (isMimicMode()) {
      drawMimic()
    } else {
      classicGroups?.syncMembership()
      refreshClassicContainerMeta()
    }
  })

  // 新增 / 属性变化时同步节点专属右键菜单（角色转换项随节点类型变化）
  eventCenter.on('node:add,node:dnd-add', (args) => {
    const data = args?.data || args
    const model = data?.id ? lf.value?.getNodeModelById(data.id) : null
    if (model) syncNodeContextMenu(model)
  })
  eventCenter.on('node:properties-change', (args) => {
    const id = args?.id || args?.data?.id
    const model = id ? lf.value?.getNodeModelById?.(id) : null
    if (model) syncNodeContextMenu(model)
  })

  // 画布空态引导：跟随节点增删刷新节点计数
  eventCenter.on('node:add,node:dnd-add,node:delete,node:deleted', () => {
    refreshClassicContainerMeta()
    updateCanvasNodeCount()
  })

  eventCenter.on('blank:click', () => {
    if (simulationSessionActive.value) return;
    // 常驻侧栏：点画布空白 = 回到「流程配置」（原先是弹流程配置抽屉）。
    // 若当前有节点属性在编，先做一次离开校验；窄屏下顺手收起侧栏把画布让出来。
    openBaseInfo(false)
  })
}

/** 关闭按钮 */
function close() {
  window.parent.postMessage({ method: "close" }, "*");
}

/**
 * 缩放视口：放大/缩小/自适应
 * @param {boolean|string|number} zoom - true=放大(内置刻度), false=缩小(内置刻度), 'fit'=fitView自适应全部节点, number=直接设置缩放比例
 */
const zoomViewport = async (zoom) => {
  if (zoom === true) {
    // 放大（使用 LogicFlow 内置刻度，每次按固定比例放大）
    lf.value.zoom(true);
  } else if (zoom === false) {
    // 缩小（使用 LogicFlow 内置刻度，每次按固定比例缩小）
    lf.value.zoom(false);
  } else if (zoom === 1) {
    // PC 端自适应：zoom(1) 重置缩放 + translateCenter 居中
    lf.value.zoom(1);
    if (lf.value.translateCenter) {
      lf.value.translateCenter();
    }
  } else if (zoom === 'fit') {
    // 自适应：显示全部节点并居中，最大缩放 100%（节点少不放大撑屏）
    if (lf.value.fitView) {
      fitViewAll();
    } else {
      // fallback
      if (lf.value.translateCenter) lf.value.translateCenter();
      lf.value.resetZoom ? lf.value.resetZoom() : lf.value.zoom(1);
    }
  } else if (typeof zoom === 'number') {
    // 直接设置缩放比例
    lf.value.zoom(zoom);
  }
};

const undoOrRedo = async (undo) => {
  if(undo){
    lf.value.undo(undo)
  }else{
    lf.value.redo(undo)
  }
  if (isMimicMode()) {
    const graph = collectFullGraphData();
    for (const node of graph.nodes.filter(hasEmbeddedConfig)) {
      logicJson.value.defConfig = updateSubProcessLayout(logicJson.value.defConfig, node.id, { collapsed: !!node.properties._collapsed });
    }
    if (graph.nodes.some(hasEmbeddedConfig)) drawMimic(graph);
  }
  if (isClassics(logicJson.value?.modelValue)) {
    refreshClassicContainerMeta();
    syncAllNodeContextMenus();
    nextTick(() => {
      syncBoundaryAttachmentLinks();
    });
  }
  // 撤销/重做可能删掉节点，刷新空态引导
  nextTick(() => updateCanvasNodeCount());
};
//清空画布：破坏性操作，先确认再执行
const clear = async () => {
    if (disabled.value || simulationSessionActive.value) return;
    try {
        await ElMessageBox.confirm('清空会删除画布上的全部节点与连线（不影响已保存的数据），确定继续？', '清空画布', {
            confirmButtonText: '清空',
            cancelButtonText: '取消',
            type: 'warning'
        });
    } catch (e) {
        return;
    }
    if (isClassics(logicJson.value.modelValue)) {
        lf.value.clearData()

        logicJson.value.defConfig = mergeDefConfig(logicJson.value.defConfig, {
            subProcessLayouts: undefined
        })
    } else {
        logicJson.value = {
            ...logicJson.value,
            ...initMimicData
        };
        drawMimic(cloneJson(logicJson.value));
    }
    markDirty();
    // 清空 / 重置后刷新节点计数（空态引导依赖）
    nextTick(() => updateCanvasNodeCount());
}

/**
 * 下载流程图
 */
function downLoad() {
  lf.value.getSnapshot(logicJson.value.flowName, {
    fileType: 'png',        // 可选：'png'、'webp'、'jpeg'、'svg'
    backgroundColor: themeColors.value.snapshotBg,
  })
}

async function downJson() {
  try {
    getBaseInfo();
    if (lf.value) {
      const graphData = collectFullGraphData()
      logicJson.value['nodes'] = graphData['nodes']
      logicJson.value['edges'] = graphData['edges']
    }
    let jsonString = logicFlowJsonToWarmFlow(logicJson.value);

    // 创建 Blob 并触发下载
    const filename = `${logicJson.value.flowName}_${logicJson.value.version}.json`;
    // 格式化用于下载
    const jsonPretty = JSON.stringify(JSON.parse(jsonString), null, 2); // 先 parse 成对象再 stringify
    const blob = new Blob([jsonPretty], { type: 'application/json' });
    const downloadUrl = window.URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = downloadUrl;
    link.setAttribute('download', filename);
    document.body.appendChild(link);
    link.click();
    link.remove();
    window.URL.revokeObjectURL(downloadUrl);
  } catch (error) {
    console.error('下载失败:', error);
  }
}

</script>

<style>

/* 常驻右侧栏：--wf-panel-w 是侧栏宽度；--wf-canvas-inset 是画布需要让开的宽度
   （宽屏两者相等；窄屏侧栏改为覆盖层，画布不再让位，inset 归零）
   宽度取 420px：实测 3 个页签（图标 + 13px 文字）需要 361px，叠加 32px 内边距 + 滚动条后
   400px 仍会把最后一个页签切掉；420px 是最窄的「3 页签完整可见」宽度 */
.design-root {
  --wf-panel-w: 420px;
  --wf-canvas-inset: var(--wf-panel-w);
  /* 开合过渡：画布让位、侧栏滑出、工具栏跟位共用一条缓动，避免各走各的节奏 */
  --wf-panel-ease: 0.24s cubic-bezier(0.4, 0, 0.2, 1);
}

/* 收起后画布吃满整屏（窄屏本来就是覆盖层，inset 已为 0） */
.design-root.is-panel-collapsed {
  --wf-canvas-inset: 0px;
}

.design-root.is-simulation {
  --wf-canvas-inset: 0px;
}

/* el-header 包着画布：不要自带白底，否则浅灰画布会被一圈白边框住 */
.el-header {
  --el-header-padding: 0;
  background: transparent !important;
  padding: 0 !important;
  height: auto !important;
  /* 侧栏收起时用 translateX(100%) 滑到右侧画布外，会把横向可滚动区域撑宽 420px；
     而 overflow-y:auto 会把 overflow-x 一并变成 auto，于是出现横向滚动条，
     一滚动整个画布被推走、右侧突出一大片空白。这里显式裁掉横向溢出。 */
  overflow-x: hidden;
}
.container {
  flex: 1;
  /* 常驻侧栏占住右侧：画布只铺满左侧剩余宽度（flex 交叉轴拉伸，不能用 width:100%） */
  width: auto;
  margin-right: var(--wf-canvas-inset, 0px);
  /* 开合侧栏时画布跟着呼吸，不要瞬移 */
  transition: margin-right var(--wf-panel-ease, 0.24s ease);
  /* 高度由 flex 自动撑满顶部栏以下的剩余空间（不再用视口减魔法数），
     iframe 嵌入 / onlyDesignShow 隐藏顶栏 / 移动端 dvh 全部自适应 */
  min-height: 400px;
  border-radius: 0;
  background: var(--wf-bg-page, #eef1f6);
  overflow: hidden;
  /* 关键：禁止浏览器默认触摸手势，让 LogicFlow 接管画布拖动 */
  touch-action: none;
  /* 确保容器有明确的定位上下文和尺寸 */
  position: relative;
}

/* ========== 常驻右侧栏：属性面板 / 流程配置共用同一个容器 ========== */
/* 注意：全局样式里有 `aside { padding: 8px 24px; line-height: 32px; ... }`（ruoyi 遗留的
   演示样式），这里逐项复位，否则面板会被撑出 48px 内边距、行高也会被拉成 32px */
.design-sidebar {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  width: var(--wf-panel-w, 0px);
  display: flex;
  flex-direction: column;
  min-height: 0;
  margin: 0;
  padding: 0;
  border-radius: 0;
  font-size: 14px;
  font-family: inherit;
  line-height: 1.5;
  background: var(--wf-bg-white, #fff);
  border-left: 1px solid var(--wf-border-lighter, #ebeef5);
  box-shadow: -10px 0 28px rgba(29, 33, 41, 0.05);
  z-index: 12;
  /* 开合走 transform（不占布局、不触发重排），收起后 visibility 一起隐藏，
     避免隐藏面板里的输入框还能被 Tab 聚焦 */
  transition: transform var(--wf-panel-ease, 0.24s ease), visibility var(--wf-panel-ease, 0.24s ease);
}

.design-root.is-panel-collapsed .design-sidebar {
  transform: translateX(100%);
  visibility: hidden;
  pointer-events: none;
}

html.dark .design-sidebar {
  background: var(--wf-bg-color, #141414);
  border-left-color: var(--wf-border-color, #333333);
}

/* 面板外壳：标题区固定、正文区滚动（流程配置用；属性面板自带同款样式） */
.panel-shell {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}

.panel-header {
  flex: none;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  min-height: 64px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--wf-border-lighter, #ebeef5);
}

html.dark .panel-header {
  border-bottom-color: var(--wf-border-color, #333333);
}

.panel-title {
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
  color: var(--wf-text-primary, #303133);
}

.panel-subtitle {
  font-size: 12px;
  line-height: 1.5;
  color: var(--wf-text-secondary, #909399);
}

.panel-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  /* 侧栏只有 420px：窄表格 / 长下拉允许横向滚动，不撑破面板 */
  overflow-x: auto;
  padding: 4px 16px 16px;
}

.panel-empty-tip {
  margin: 24px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--wf-text-placeholder, #c0c4cc);
}

/* 流程配置表单：BaseInfo 原按 960px 大对话框设计，收进侧栏后按面板密度排。
   选择器带上 .panel-body 提高优先级，压过 baseInfo.vue 自己的 scoped 规则 */
.design-sidebar .panel-body .dialogForm {
  max-width: 100%;
  margin: 8px auto 0;
}

.design-sidebar .panel-body .el-form-item {
  margin-bottom: 16px;
}

.design-sidebar .panel-body .el-input__wrapper,
.design-sidebar .panel-body .el-select .el-input__wrapper,
.design-sidebar .panel-body .el-textarea__inner {
  border-radius: 8px;
}

.design-sidebar .panel-body .radio-card-warning {
  margin-top: 6px;
  padding: 5px 9px;
  font-size: 11px;
}

/* 开合把手：一条贴在侧栏左边缘的竖条，宽屏 / 窄屏都常驻。
   展开时压在侧栏边框上（右移 -14px），收起时贴到视口右边缘 */
.sidebar-handle {
  position: absolute;
  top: 50%;
  right: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 56px;
  margin: 0;
  padding: 0;
  transform: translateY(-50%);
  color: var(--wf-text-secondary, #909399);
  background: var(--wf-bg-white, #fff);
  border: 1px solid var(--wf-border-lighter, #ebeef5);
  border-right: none;
  border-radius: 10px 0 0 10px;
  box-shadow: -4px 0 14px rgba(29, 33, 41, 0.08);
  cursor: pointer;
  z-index: 13;
  transition: right var(--wf-panel-ease, 0.24s ease), color 0.18s ease,
    background-color 0.18s ease, border-color 0.18s ease;
}

.sidebar-handle:not(.is-collapsed) {
  right: calc(var(--wf-canvas-inset, 0px) - 14px);
}

.sidebar-handle svg {
  width: 14px;
  height: 14px;
  /* 展开时箭头朝右（点一下收到右边）；收起时朝左（点一下拉出来） */
  transition: transform var(--wf-panel-ease, 0.24s ease);
}

.sidebar-handle:not(.is-collapsed) svg {
  transform: rotate(180deg);
}

.sidebar-handle:hover,
.sidebar-handle:focus-visible {
  color: var(--wf-primary, #409eff);
  background: var(--wf-primary-light, #ecf5ff);
  border-color: var(--wf-primary, #409eff);
  outline: none;
}

html.dark .sidebar-handle {
  color: var(--wf-text-secondary, #a3a6ad);
  background: var(--wf-bg-white, #1f2937);
  border-color: var(--wf-border-color, #333333);
}

html.dark .sidebar-handle:hover,
html.dark .sidebar-handle:focus-visible {
  color: var(--wf-primary, #409eff);
  background: rgba(64, 158, 255, 0.16);
  border-color: var(--wf-primary, #409eff);
}

/* 不支持 dvh 的老浏览器：根容器回退到 100vh（行内 100dvh 会被忽略） */
@supports not (height: 100dvh) {
  .design-root {
    height: 100vh;
  }
}

/* LogicFlow 内部 SVG 画布层 */
.container :deep(.lf-canvas-overlay),
.container :deep(.lf-graph) {
  touch-action: none;
}

/* 边界事件附着连线：虚线无箭头，表示附着触发而非流转走向 */
.wf-boundary-link-layer {
  pointer-events: none;
}

.wf-boundary-link {
  fill: none;
  stroke: var(--wf-primary, #409eff);
  stroke-width: 1.5;
  stroke-dasharray: 4 4;
  opacity: .8;
  vector-effect: non-scaling-stroke;
}

.wf-boundary-link-anchor {
  fill: var(--wf-primary, #409eff);
  opacity: .85;
}

/* 确保 SVG 画布在移动端可见且有正确尺寸（真机关键修复） */
.container :deep(svg) {
  display: block !important;
  width: 100% !important;
  height: 100% !important;
}

.container :deep(.lf-container-bg) {
  display: block !important;
  background-color: var(--wf-bg-page, #f8f9fb) !important;
}

html.dark .container {
  background-color: var(--wf-bg-color, #141414) !important;
}

html.dark .container :deep(.lf-container-bg) {
  background-color: var(--wf-bg-color, #141414) !important;
}

/* ========== 画布空态引导（.container 的兄弟覆盖层，见模板内注释） ========== */
.canvas-empty-guide {
  position: absolute;
  /* 只覆盖画布区：右侧留给常驻侧栏 */
  inset: 0 var(--wf-canvas-inset, 0px) 0 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  /* 纯引导展示：不挡画布的点击 / 拖拽 */
  pointer-events: none;
  user-select: none;
  z-index: 1;
  color: var(--wf-text-placeholder, #c0c4cc);
  transition: right var(--wf-panel-ease, 0.24s ease);
}

.canvas-empty-guide-icon {
  width: 48px;
  height: 48px;
  margin: 0 auto 12px;
  color: var(--wf-text-placeholder, #c0c4cc);
  opacity: 0.8;
}

.canvas-empty-guide-title {
  margin: 0 0 6px;
  font-size: 15px;
  font-weight: 500;
  color: var(--wf-text-secondary, #909399);
}

.canvas-empty-guide-desc {
  margin: 0;
  font-size: 13px;
  color: var(--wf-text-placeholder, #c0c4cc);
  line-height: 1.6;
}

/* ========== Logo 水印 ========== */
.logo-text {
  position: absolute;
  font-weight: bold;
  /* 右侧让开常驻侧栏 */
  right: calc(var(--wf-canvas-inset, 0px) + 50px);
  bottom: 10px;
  font-size: 14px;
  color: var(--wf-text-placeholder, #c0c4cc);
  opacity: 0.5;
  z-index: 1;
  letter-spacing: 1px;
  user-select: none;
  transition: right var(--wf-panel-ease, 0.24s ease);
}

/* ========== 顶部导航栏 ========== */
.design-header {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 20px;
  background: var(--wf-bg-white, #fff);
  border-bottom: 1px solid #e2e8f0;
  min-height: 56px;
}

.header-left {
  flex: 0 0 auto;
  min-width: 180px;
}

.header-center {
  position: absolute;
  left: 50%;
  transform: translateX(-50%);
  display: flex;
  justify-content: center;
}

.header-right {
  flex: 0 0 auto;
  min-width: 120px;
  display: flex;
  align-items: center;
  gap: 8px;
  justify-content: flex-end;
}

.header-right .el-button + .el-button {
  margin-left: 0;
}

.simulation-entry-btn {
  border-radius: 10px;
  border-color: var(--wf-border-light, #e4e7ed);
  background: var(--wf-bg-white, #fff);
  color: var(--wf-primary, #409eff);
}

.simulation-entry-btn:hover:not(:disabled),
.simulation-entry-btn.is-active {
  border-color: var(--wf-primary, #409eff);
  background: var(--wf-primary-light, #ecf5ff);
  color: var(--wf-primary, #409eff);
}

/* ========== 流程名称 ========== */
.flow-name-wrapper {
  display: flex;
  align-items: center;
}

.flow-name {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
  font-size: 15px;
  max-width: 320px;
  color: #1e293b;
  padding: 8px 14px;
  background: var(--wf-bg-white, #fff);
  border-radius: 8px;
  border: 1px solid var(--wf-border-light, #e2e8f0);
  cursor: default;
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
  font-family: inherit;
}

html.dark .flow-name {
  color: var(--wf-text-primary) !important;
}

.flow-name-text {
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.flow-name:hover {
  border-color: #3b82f6;
  box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.1);
}

/* 可点击的流程名称 = 流程配置面板入口：button 语义 + 编辑铅笔暗示，键盘可达 */
.flow-name--editable {
  cursor: pointer;
}

.flow-name--editable:focus-visible {
  outline: 2px solid var(--wf-primary, #409eff);
  outline-offset: 2px;
}

.flow-name--editable:active {
  transform: scale(0.98);
}

.flow-name-edit-icon {
  flex: none;
  color: #94a3b8;
  transition: color 0.2s ease;
}

.flow-name--editable:hover .flow-name-edit-icon,
.flow-name--editable:focus-visible .flow-name-edit-icon {
  color: var(--wf-primary, #409eff);
}

/* ========== 保存按钮 ========== */
.save-btn {
  display: flex;
  align-items: center;
  gap: 6px;
  background: var(--wf-primary, #409eff) !important;
  border: none !important;
  color: #fff !important;
  font-weight: 500;
  font-size: 14px;
  padding: 9px 22px !important;
  border-radius: 10px !important;
  box-shadow: 0 2px 8px rgba(64, 158, 255, 0.28);
  transition: all 0.2s ease !important;
}

.save-btn:hover {
  background: var(--wf-primary-dark, #2b7de9) !important;
}

/* Element Plus 会把按钮默认插槽内容包进一层 span，
   导致 .save-btn 上的 gap 作用不到「图标 + 文字」之间。
   这里让该包裹层成为 flex 容器，恢复图标与文字的间距与垂直居中。 */
.save-btn > span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.save-btn .save-icon {
  width: 16px;
  height: 16px;
}

/* 未保存小圆点：白点 + 主色描边，在实心主色按钮上依然可辨 */
.save-btn .save-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 0 0 2px rgba(255, 255, 255, 0.28);
}

/* ========== 保存前检查清单 ========== */
.flow-check-dialog .flow-check-desc {
  margin: 0 0 12px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--wf-text-regular, #606266);
}

.flow-check-dialog .flow-check-list {
  margin: 0;
  padding: 0;
  list-style: none;
  max-height: 320px;
  overflow-y: auto;
}

.flow-check-dialog .flow-check-list li {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--wf-radius-sm, 4px);
  font-size: 13px;
  line-height: 1.5;
  border-left: 3px solid var(--wf-danger, #f56c6c);
  background: rgba(245, 108, 108, 0.06);
  margin-bottom: 8px;
}

/* 可定位项：点击选中并居中到画布节点 */
.flow-check-dialog .flow-check-list li.is-locatable {
  cursor: pointer;
}

.flow-check-dialog .flow-check-list li.is-locatable:hover {
  background: rgba(245, 108, 108, 0.12);
}

.flow-check-name {
  flex: none;
  font-weight: 600;
  color: var(--wf-text-primary, #303133);
  max-width: 40%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.flow-check-message {
  flex: 1;
  min-width: 0;
  color: var(--wf-text-regular, #606266);
}

.flow-check-action {
  flex: none;
  font-size: 12px;
  color: var(--wf-primary, #409eff);
}

/* ========== 暗黑模式适配（CSS 变量驱动） ========== */
html.dark .design-header {
  background: var(--wf-bg-white);
  border-bottom-color: var(--wf-border-color);
}

/* 暗黑模式：保存按钮统一主色，扁平 */
html.dark .save-btn {
  background: var(--wf-primary, #409eff) !important;
  box-shadow: none !important;
}
html.dark .save-btn:hover {
  background: var(--wf-primary-dark, #2b7de9) !important;
}

/* 工具栏区域（el-header 包着画布）保持透明，避免盖住浅灰画布 */
html.dark .el-header {
  --el-bg-color: transparent;
  background-color: transparent;
}

/* flow-name 的暗黑样式已在 L830-832 通过 CSS 变量 + !important 处理 */

html.dark .logo-text {
  color: var(--wf-text-secondary);
}

/* ========== 画布辅助：框选选区 ========== */
/* 引擎默认是橙色虚线（#ffab03），换成主色柔光矩形，与节点选中框同一套视觉 */
.container .lf-selection-select {
  border: 1.5px solid var(--wf-primary, #409eff);
  background: rgba(64, 158, 255, 0.08);
  border-radius: var(--wf-radius-sm, 4px);
}

html.dark .container .lf-selection-select {
  background: rgba(64, 158, 255, 0.16);
}

/* ========== 画布辅助：小地图 ========== */
.container .lf-mini-map {
  padding: 6px;
  background: var(--wf-bg-white, #fff);
  border: 1px solid var(--wf-border-lighter, #ebeef5);
  border-radius: var(--wf-radius, 8px);
  box-shadow: 0 4px 16px rgba(29, 33, 41, 0.08);
  /* 画布内浮层：高于节点 / 连线与空态引导，低于常驻侧栏（12） */
  z-index: 8;
}

.container .lf-mini-map-graph {
  background: var(--wf-bg-page, #eef1f6);
  border-radius: var(--wf-radius-sm, 4px);
}

/* 缩略图内层是插件另起的 LogicFlow 实例，不跟随我们的主题，底色要单独盖住 */
.container .lf-mini-map .lf-graph {
  background: var(--wf-bg-page, #eef1f6);
}

/* 取景框：主色柔光，和设计器选中框同一套语义 */
.container .lf-minimap-viewport {
  background-color: rgba(64, 158, 255, 0.14);
  border: 1px solid rgba(64, 158, 255, 0.45);
  border-radius: var(--wf-radius-sm, 4px);
}

html.dark .container .lf-mini-map {
  background: var(--wf-bg-color, #141414);
  border-color: rgba(255, 255, 255, 0.12);
  box-shadow: 0 4px 16px rgba(0, 0, 0, 0.4);
}

/* 暗黑下 bgColor / bgPage 是同一个值，缩略图会和容器糊成一片，用浮层底色 token 抬一档 */
html.dark .container .lf-mini-map-graph,
html.dark .container .lf-mini-map .lf-graph {
  background: var(--wf-tooltip-bg, #1f1f1f);
}

/* ========== 响应式适配：平板端 (<= 1024px) ========== */
@media (max-width: 1024px) {
  /* 侧栏改为覆盖画布：画布不再让位，面板宽度按视口收窄 */
  .design-root {
    --wf-panel-w: min(420px, 88vw);
    --wf-canvas-inset: 0px;
  }

  .design-sidebar {
    box-shadow: -12px 0 32px rgba(29, 33, 41, 0.16);
  }

  /* 覆盖层展开时把手跟着面板左边缘走（画布 inset 恒为 0，不能再用它算位置） */
  .sidebar-handle:not(.is-collapsed) {
    right: calc(var(--wf-panel-w, 0px) - 14px);
  }

  .design-header {
    padding: 10px 12px;
    min-height: 50px;
  }

  .header-left {
    min-width: 120px;
  }

  .header-right {
    min-width: 80px;
  }

  /* 流程名称缩短 */
  .flow-name {
    max-width: 180px;
    font-size: 14px;
    padding: 6px 12px;
  }

  /* 保存按钮缩小 */
  .save-btn {
    padding: 8px 16px !important;
    font-size: 13px;
  }

  /* Logo 水印隐藏，避免遮挡 */
  .logo-text {
    display: none;
  }
}

/* ========== 响应式适配：手机端 (<= 768px) ========== */
@media (max-width: 768px) {
  .design-header {
    padding: 6px 8px;
    min-height: 44px;
    /* 不换行，三栏强制一行 */
  }

  /* 步骤标签独占一行居中 */
  .header-left {
    min-width: auto;
    flex: 0 0 auto;
    overflow: hidden;
    max-width: 30%;
  }

  .header-center {
    position: static;
    left: auto;
    transform: none;
    flex: 1 1 auto; /* 占据中间剩余空间，不换行 */
    justify-content: center;
  }

  .header-right {
    min-width: auto;
    flex: 0 0 auto;
    justify-content: flex-end;
  }

  /* 流程名称进一步压缩 */
  .flow-name {
    max-width: 120px;
    font-size: 12px;
    padding: 4px 8px;
    border-radius: 6px;
  }

  /* 保存按钮更小 */
  .save-btn {
    padding: 6px 10px !important;
    font-size: 12px;
    border-radius: 8px !important;
    box-shadow: 0 2px 6px rgba(16, 185, 129, 0.2);
  }

  .save-btn .save-icon {
    width: 14px;
    height: 14px;
  }

  /* 画布容器高度调整 */
  .container {
    height: calc(100dvh - 90px);
    min-height: 300px;
  }
}

/* ========== 响应式适配：超小屏 (<= 480px) ========== */
@media (max-width: 480px) {
  .design-header {
    padding: 4px 6px;
    min-height: 36px;
  }

  /* 流程名称极短 */
  .flow-name {
    max-width: 70px;
    font-size: 11px;
    padding: 3px 5px;
    border-radius: 4px;
  }

  .flow-name svg {
    display: none; /* 超小屏隐藏图标省空间 */
  }

  /* 保存按钮极小 */
  .save-btn {
    padding: 4px 7px !important;
    font-size: 11px;
    gap: 2px;
    border-radius: 6px !important;
  }

  .save-btn .save-icon {
    width: 12px;
    height: 12px;
  }

  /* 画布容器更矮 */
  .container {
    height: calc(100dvh - 75px);
    min-height: 220px;
  }
}

</style>
