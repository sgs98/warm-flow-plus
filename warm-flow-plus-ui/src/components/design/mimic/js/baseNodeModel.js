import {HtmlNodeModel} from "@logicflow/core";
import {setCommonStyle} from "@/components/design/common/js/tool";

export class BaseNodeModel extends HtmlNodeModel {

  setAttributes() {
    // 布局层会为内置子流程容器写入包住内部节点的尺寸，普通节点保持 260×76。
    this.width = Number(this.properties.width) || 260;
    this.height = Number(this.properties.height) || 76;
    this.radius = 14;
    this.properties.width = this.width;
    this.properties.height = this.height;
    this.inputData = this.text.value

  }
  getNodeStyle() {
    const style = setCommonStyle(super.getNodeStyle(), this.properties, "node", "mimic");
    // 视觉由 Vue 卡片承担，避免 HtmlNode 再描一层灰框
    style.fill = 'transparent';
    style.stroke = 'transparent';
    return style;
  }

  getData () {
    const data = super.getData()
    data.text.value = this.inputData
    return data
  }

  getTextStyle() {
    const style = super.getTextStyle();
    style.display = 'none';
    return style;
  }

}
