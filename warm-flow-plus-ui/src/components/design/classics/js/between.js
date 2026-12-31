import {RectNode, RectNodeModel, h} from "@logicflow/core";
import {DynamicGroupNodeModel} from '@logicflow/extension';
import {setCommonStyle, applyClassicDesignColor} from "@/components/design/common/js/tool.js";
import {handlerFeedback} from "@/api/flow/definition.js";

// 组签摘要：组配置随 nodeConfig 透传，卡片副标题展示组数与组间顺序
function groupSignSummary(nodeConfig) {
  try {
    const parsed = JSON.parse(nodeConfig || '{}');
    const section = parsed.groupSign || {};
    const groups = Array.isArray(section.groups) ? section.groups : [];
    return `组签·${groups.length}组·${section.order === 'sequence' ? '顺序' : '并行'}`;
  } catch (e) {
    return '组签';
  }
}

// 事件节点设计态语义色：品红，与左侧事件节点图标、侧栏底色保持一致
const EVENT_COLOR_RGB = '217,70,239';
// 闪电图标路径（Material bolt，viewBox 0 0 24 24），事件节点标识
const BOLT_PATH = 'M11 21h-1l1-7H7.5c-.58 0-.57-.32-.38-.66.19-.34.05-.08.07-.12C8.48 10.94 10.42 7.54 13 3h1l-1 7h3.5c.49 0 .56.33.47.51l-.07.15C12.96 17.55 11 21 11 21z';

// 内置子流程容器：从 nodeConfig 解析 embeddedSubProcess 配置
function readEmbeddedConfig(nodeConfig) {
  try {
    const parsed = typeof nodeConfig === 'object' ? nodeConfig : JSON.parse(nodeConfig || '{}');
    return parsed && parsed.embeddedSubProcess && typeof parsed.embeddedSubProcess === 'object'
      ? parsed.embeddedSubProcess : null;
  } catch (e) {
    return null;
  }
}

class BetweenModel extends DynamicGroupNodeModel {

  initNodeData(data) {
    super.initNodeData(data);
    this.isGroup = this.hasEmbeddedSubProcess();
    if (!this.isGroup) this.zIndex = 1;
    this.collapsedWidth = 160;
    this.collapsedHeight = 88;
    this.fetchHandlerName();
  }

  // 同一个 between 契约承载审批、事件和内置容器，仅容器激活 DynamicGroup 行为。
  setAttributes() {
    if (!this.properties) return;
    const wasGroup = this.isGroup;
    this.isGroup = this.hasEmbeddedSubProcess();
    if (this.isGroup) {
      if (!wasGroup) this.zIndex = -10000;
      this.radius = 12;
      this.resizable = true;
      this.minWidth = 360;
      this.minHeight = 220;
      if (!this._togglingCollapse) {
        this.width = this.isCollapsed ? 160 : Math.max(Number(this.properties.width) || 360, 360);
        this.height = this.isCollapsed ? 88 : Math.max(Number(this.properties.height) || 220, 220);
      }
    } else {
      this.zIndex = 1;
      this.width = 100;
      this.height = 80;
      this.radius = 8;
      this.resizable = false;
      this.isCollapsed = false;
    }
    this.setTextPosition();
  }

  // 原生分组折叠会把中心移到左上角；业务坐标保持中心不变，避免模式切换和保存后漂移。
  collapse() {
    const { x, y } = this;
    super.collapse();
    this.x = x;
    this.y = y;
    this.setTextPosition();
  }

  expand() {
    const { x, y } = this;
    super.expand();
    this.x = x;
    this.y = y;
    this.setTextPosition();
  }

  toggleCollapse(collapsed) {
    if (!this.isGroup || this.isCollapsed === !!collapsed) return;
    this._togglingCollapse = true;
    try {
      super.toggleCollapse(collapsed);
    } finally {
      this._togglingCollapse = false;
    }
  }

  setTextPosition() {
    if (!this.text) return;
    this.text.x = this.x;
    this.text.y = this.isGroup && !this.isCollapsed ? this.y - this.height / 2 + 24 : this.y;
  }

  isAllowAppendIn(node) {
    return (node.properties?.scopeNodeCode || '') === this.id;
  }

  createVirtualEdge(config, realEdgeId) {
    this.graphModel._wfCreatingVirtualEdge = true;
    try {
      return super.createVirtualEdge(config, realEdgeId);
    } finally {
      this.graphModel._wfCreatingVirtualEdge = false;
    }
  }

  getData() {
    // 普通节点不要生成插件 children 字段。
    return this.isGroup ? super.getData() : RectNodeModel.prototype.getData.call(this);
  }

  getHistoryData() {
    return this.getData();
  }

  getTextStyle() {
    return RectNodeModel.prototype.getTextStyle.call(this);
  }

  hasEmbeddedSubProcess() {
    return !!readEmbeddedConfig(this.properties?.nodeConfig);
  }


  // 运行态判定：流程图带运行态颜色配置，或节点已带运行状态字段
  isRuntime() {
    const {chartStatusColor, status} = this.properties;
    const hasColor = Array.isArray(chartStatusColor) && chartStatusColor.length > 0;
    return hasColor || (status !== undefined && status !== null && status !== '');
  }

  // 运行态下仅已完成（status=2）节点展示办理人，未完成节点隐藏
  shouldShowHandler() {
    return !this.isRuntime() || Number(this.properties.status) === 2;
  }

  // 办理人名称回显：与仿钉钉卡片共用 handler-feedback 接口，
  // 结果写入 properties 触发视图重绘，卡片副标题展示。
  // 运行态未完成节点不请求、不展示，避免暴露未办理节点的办理人。
  fetchHandlerName() {
    if (this.hasEmbeddedSubProcess()) return;
    if (this.properties.cooperateType === 'group') {
      this.setProperties({_handlerName: groupSignSummary(this.properties.nodeConfig)});
      return;
    }
    const flag = this.properties.permissionFlag;
    if (!flag || this.properties._handlerName || !this.shouldShowHandler()) {
      return;
    }
    handlerFeedback({storageIds: flag.split("@@")}).then(response => {
      if (response.code === 200 && response.data) {
        this.setProperties({_handlerName: response.data.map(item => item.handlerName).join('、')});
      }
    }).catch(() => {});
  }

  getNodeStyle() {
    const style = setCommonStyle(super.getNodeStyle(), this.properties, "node");
    // 设计态语义色：事件节点用品红，中间 / 审批节点用品牌蓝
    // 内置子流程容器：靛蓝语义色；事件节点品红；普通审批节点品牌蓝
    const designRgb = this.hasEmbeddedSubProcess()
        ? '99,102,241'
        : (this.properties.eventType ? EVENT_COLOR_RGB : '64,158,255');
    return applyClassicDesignColor(style, this.properties, designRgb);
  }
}

class BetweenView extends RectNode {

  getResizeControl() {
    return this.props.model.isCollapsed ? null : super.getResizeControl();
  }

  /** 现代化审批/任务图标：柔和色块章 + 语义色符号（事件节点改用闪电标识） */
  getIconShape() {
    const {model} = this.props;
    const {x, y} = model;
    if (model.hasEmbeddedSubProcess()) {
      // 折叠汇总卡宽度有限：不绘制图标，保留标题 / 副标题 / 展开按钮
      return h('g', {}, []);
    }
    const style = model.getNodeStyle();
    const sc = style._statusColorRGB || '166,178,189';
    const isDark = typeof document !== 'undefined' && document.documentElement.classList.contains('dark');
    const size = 24;
    const iconX = x - 40; // 左上角
    const iconY = y - 32; // 底边 y-8，避开居中标题的纵向区间

    // 事件节点：闪电（触发）标识；普通中间 / 审批节点：「用户 + 对勾」标识
    const glyph = model.properties.eventType
        ? [
          h('path', {
            d: BOLT_PATH,
            fill: `rgb(${sc})`,
          }),
        ]
        : [
          // 用户 + 对勾标识
          h('circle', {
            cx: 10.2, cy: 9.2, r: 3.4,
            fill: 'none',
            stroke: `rgb(${sc})`,
            strokeWidth: 1.7,
          }),
          h('path', {
            d: 'M4.6 18.4c1-2.8 3-4.2 5.6-4.2 1 0 1.9.2 2.7.6',
            fill: 'none',
            stroke: `rgb(${sc})`,
            strokeWidth: 1.7,
            strokeLinecap: 'round',
          }),
          h('path', {
            d: 'M14.6 15.6l2 2 3.6-4',
            fill: 'none',
            stroke: `rgb(${sc})`,
            strokeWidth: 1.8,
            strokeLinecap: 'round',
            strokeLinejoin: 'round',
          }),
        ];

    return h(
        'g',
        {},
        [
          // 柔和色块章（语义色低饱和底）
          h('rect', {
            x: iconX,
            y: iconY,
            width: size,
            height: size,
            rx: 7,
            ry: 7,
            fill: `rgba(${sc}, ${isDark ? 0.16 : 0.1})`,
          }),
          h(
              'svg',
              {
                x: iconX + 3,
                y: iconY + 3,
                width: size - 6,
                height: size - 6,
                viewBox: '0 0 24 24',
              },
              glyph
          ),
        ]
    );
  }

  /** 底部办理人副标题（运行态未完成节点不展示） */
  getSubtitleShape() {
    const {model} = this.props;
    const {x, y, width, height} = model;
    const style = model.getNodeStyle();
    const isDark = typeof document !== 'undefined' && document.documentElement.classList.contains('dark');
    // 容器摘要只用于展示，不能覆盖切回普通审批时的办理人。
    const count = Number(model.properties._memberCount);
    const name = model.isGroup
        ? (count > 0 ? `内置子流程 · ${count} 个节点` : '内置子流程')
        : model.properties._handlerName;
    if (!name || !model.shouldShowHandler()) {
      return null;
    }
    const collapsed = !!model.isCollapsed;
    // 普通审批卡宽 100、副标题 10px：按卡宽限制字符数，避免多办理人时文字溢出卡片
    const limit = model.isGroup ? (collapsed ? 14 : 28) : Math.max(4, Math.floor(((width || 100) - 16) / 10));
    return h('text', {
      x,
      y: model.isGroup && !collapsed ? y - height / 2 + 46 : y + (height || 80) / 2 - 12,
      fontSize: collapsed ? 10 : 10,
      fill: isDark ? '#a3a6ad' : '#86909c',
      style: {
        userSelect: 'none',
        textAnchor: 'middle',
        dominantBaseline: 'middle',
      },
    }, name.length > limit ? name.slice(0, limit) + '…' : name);
  }

  /** 内置子流程折叠 / 展开按钮（SVG 顶部右侧） */
  getCollapseToggleShape() {
    const { model } = this.props;
    if (!model.hasEmbeddedSubProcess || !model.hasEmbeddedSubProcess()) {
      return null;
    }
    // 运行态进度图为只读视图，不渲染折叠 / 展开按钮
    if (typeof window === 'undefined' || !window.__WF_FLOW_DESIGN_MODE__) {
      return null;
    }
    const style = model.getNodeStyle();
    const sc = style._statusColorRGB || '99,102,241';
    const isDark = typeof document !== 'undefined' && document.documentElement.classList.contains('dark');
    const collapsed = !!model.isCollapsed;
    const { x, y, width, height } = model;
    const cx = x + width / 2 - 18;
    const cy = y - height / 2 + 18;
    const toggle = (ev) => {
      if (ev?.stopPropagation) ev.stopPropagation();
      if (ev?.preventDefault) ev.preventDefault();
      model.graphModel?.eventCenter?.emit('embedded:toggle-collapse', { id: model.id });
    };
    const plus = collapsed
        ? `M${cx - 4} ${cy} H${cx + 4} M${cx} ${cy - 4} V${cy + 4}`
        : `M${cx - 4} ${cy} H${cx + 4}`;
    return h('g', {
      className: 'wf-embedded-toggle',
      style: { cursor: 'pointer' },
      onClick: toggle,
      onMouseDown: (ev) => { if (ev?.stopPropagation) ev.stopPropagation(); },
    }, [
      h('title', {}, collapsed ? '展开内置子流程' : '折叠内置子流程'),
      h('circle', {
        cx, cy, r: 10,
        fill: isDark ? `rgba(${sc}, 0.28)` : `rgba(${sc}, 0.14)`,
        stroke: `rgba(${sc}, 0.55)`,
        strokeWidth: 1,
      }),
      h('path', {
        d: plus,
        fill: 'none',
        stroke: `rgb(${sc})`,
        strokeWidth: 1.7,
        strokeLinecap: 'round',
      }),
    ]);
  }

  // 自定义节点外观
  getShape() {
    const { model } = this.props;
    const { x, y, width, height, radius } = model;
    const style = model.getNodeStyle();
    const sc = style._statusColorRGB || '166,178,189';
    const isDark = typeof document !== 'undefined' && document.documentElement.classList.contains('dark');

    return h('g', {style: {cursor: 'pointer'}}, [
      // 定义渐变和滤镜
      h('defs', {}, [
        // 卡片背景填充（暗黑模式适配）
        h('linearGradient', { id: `card-bg-${model.id}`, x1: '0%', y1: '0%', x2: '0%', y2: '100%' }, [
          h('stop', { offset: '0%', stopColor: isDark ? `rgba(${sc}, 0.06)` : '#ffffff' }),
          h('stop', { offset: '100%', stopColor: isDark ? `rgba(${sc}, 0.03)` : '#f8fafc' }),
        ]),
        // 卡片阴影（暗黑模式加深）
        h('filter', { id: `card-shadow-${model.id}`, x: '-20%', y: '-20%', width: '140%', height: '140%' }, [
          h('feDropShadow', { dx: 0, dy: 3, stdDeviation: 6, floodColor: '#000', floodOpacity: isDark ? 0.4 : 0.05 }),
          h('feDropShadow', { dx: 0, dy: 1, stdDeviation: 2, floodColor: '#000', floodOpacity: isDark ? 0.2 : 0.025 }),
        ]),
        // 顶部光泽渐变（暗黑模式减弱）
        h('linearGradient', { id: `card-top-${model.id}`, x1: '0%', y1: '0%', x2: '100%', y2: '0%' }, [
          h('stop', { offset: '0%', stopColor: `rgba(${sc}, ${isDark ? 0.06 : 0.12})` }),
          h('stop', { offset: '50%', stopColor: `rgba(${sc}, ${isDark ? 0.02 : 0.03})` }),
          h('stop', { offset: '100%', stopColor: `rgba(255,255,255,0)` }),
        ]),
      ]),

      // 主卡片矩形（暗黑模式使用深色渐变填充）
      h('rect', {
        x: x - width / 2,
        y: y - height / 2,
        rx: radius,
        ry: radius,
        width,
        height,
        fill: isDark ? `url(#card-bg-${model.id})` : style.fill,
        stroke: style.stroke,
        strokeWidth: style.strokeWidth || 1.5,
        strokeLinejoin: 'round',
        filter: `url(#card-shadow-${model.id})`,
      }),

      // 顶部渐变光泽条
      h('rect', {
        x: x - width / 2 + 1,
        y: y - height / 2 + 1,
        rx: radius,
        ry: radius,
        width: width - 2,
        height: height * 0.18,
        fill: `url(#card-top-${model.id})`,
        clipPath: `inset(0 0 ${height * 0.82}px 0 round ${radius}px)`,
      }),


      // 图标
      this.getIconShape(),
      // 办理人 / 子流程副标题
      this.getSubtitleShape(),
      // 内置子流程折叠 / 展开按钮
      this.getCollapseToggleShape(),
    ]);
  }
}

export default {
  type: "between",
  model: BetweenModel,
  view: BetweenView,
};
