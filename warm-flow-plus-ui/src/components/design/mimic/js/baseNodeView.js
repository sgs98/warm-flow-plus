import { HtmlNode } from "@logicflow/core";
import baseNode from '../vue/baseNode.vue'
import { createApp, h } from 'vue';
import {ClickOutside} from "element-plus";

export class BaseNodeView extends HtmlNode {

  constructor(props) {
    super(props)
    this.isMounted = false
    const nodeStyle = props.model.getNodeStyle()
    this.r = h(baseNode, {
      text: props.model.inputData,
      permissionFlag: props.model.properties.permissionFlag,
      collaborativeWay: props.model.properties.collaborativeWay,
      nodeRatio: props.model.properties.nodeRatio,
      cooperateType: props.model.properties.cooperateType,
      selected: props.model.isSelected,
      chartStatusColor: props.model.properties.chartStatusColor,
      status: props.model.properties.status,
      nodeConfig: props.model.properties.nodeConfig,
      eventType: props.model.properties.eventType,
      eventName: props.model.properties.eventName,
      readOnly: props.graphModel.editConfigModel.isSilentMode,
      collapsed: !!props.model.properties._collapsed,
      onToggleCollapse: () => props.graphModel.eventCenter.emit('embedded:toggle-collapse', { id: props.model.id }),
      embeddedCount: props.model.properties._embeddedCount || 0,
      embeddedNested: !!props.model.properties._embeddedNested,
      type: props.model.type,
      fill: nodeStyle.fill,
      stroke: nodeStyle._statusHex || nodeStyle.stroke,
      onUpdateNodeName: (nodeName) => {
        props.model.text.value = nodeName
        props.graphModel.eventCenter.emit("update:nodeName", {id: props.model.id, nodeName: nodeName});
      },
      onEditNode: () => {
        props.graphModel.eventCenter.emit("edit:node", {id: props.model.id, click: true});
      },
      onDeleteNode: () => {
        props.graphModel.eventCenter.emit("delete:node", {id: props.model.id});
      }
    })
    this.app = createApp({
      render: () => this.r
    })
    this.app.directive('click-outside', ClickOutside);
  }

  shouldUpdate() {
    const currentProperties = JSON.parse(this.currentProperties)
    if (this.preProperties) {
      const preProperties = JSON.parse(this.preProperties)
      let flag = false
      if (currentProperties.permissionFlag !== preProperties.permissionFlag
          || currentProperties.collaborativeWay !== preProperties.collaborativeWay
          || currentProperties.nodeRatio !== preProperties.nodeRatio
          || currentProperties.cooperateType !== preProperties.cooperateType
          || currentProperties.status !== preProperties.status
          || currentProperties.nodeConfig !== preProperties.nodeConfig
          || currentProperties.eventType !== preProperties.eventType
          || currentProperties.eventName !== preProperties.eventName
          || currentProperties.chartStatusColor !== preProperties.chartStatusColor
          || currentProperties._collapsed !== preProperties._collapsed
          || currentProperties._embeddedCount !== preProperties._embeddedCount
          || currentProperties._embeddedNested !== preProperties._embeddedNested) {
        this.preProperties = this.currentProperties;
        flag = true
      }
      if (this.props.model.text.value!== this.preText) {
        this.preText = this.props.model.text.value
        flag = true
      }
      // 选中态变化也要重渲染：卡片显示选中光圈
      if (this.props.model.isSelected !== this.preSelected) {
        this.preSelected = this.props.model.isSelected
        flag = true
      }
      return flag
    }

    this.preProperties = this.currentProperties;
    this.preText = this.props.model.text.value
    this.preSelected = this.props.model.isSelected
    return true;
  }


  setHtml(rootEl) {
    if (!this.isMounted) {
      this.isMounted = true
      const node = document.createElement('div')
      node.style.width = '100%'
      node.style.height = '100%'
      rootEl.appendChild(node)
      this.app.mount(node)
    } else {
      this.r.component.props.text = this.props.model.text.value
      this.r.component.props.permissionFlag = this.props.model.properties.permissionFlag
      this.r.component.props.collaborativeWay = this.props.model.properties.collaborativeWay
      this.r.component.props.nodeRatio = this.props.model.properties.nodeRatio
      this.r.component.props.cooperateType = this.props.model.properties.cooperateType
      // 切换执行轮次时 LogicFlow 会复用同一节点，颜色也要跟随新状态刷新。
      const nodeStyle = this.props.model.getNodeStyle()
      this.r.component.props.stroke = nodeStyle._statusHex || nodeStyle.stroke
      this.r.component.props.status = this.props.model.properties.status
      this.r.component.props.nodeConfig = this.props.model.properties.nodeConfig
      this.r.component.props.eventType = this.props.model.properties.eventType
      this.r.component.props.eventName = this.props.model.properties.eventName
      this.r.component.props.chartStatusColor = this.props.model.properties.chartStatusColor
      this.r.component.props.collapsed = !!this.props.model.properties._collapsed
      this.r.component.props.embeddedCount = this.props.model.properties._embeddedCount || 0
      this.r.component.props.embeddedNested = !!this.props.model.properties._embeddedNested
      this.r.component.props.selected = this.props.model.isSelected
    }
  }
}
