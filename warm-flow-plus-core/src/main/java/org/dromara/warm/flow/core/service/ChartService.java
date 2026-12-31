/*
 *    Copyright 2024-2025, Warm-Flow (290631660@qq.com).
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 *    you may not use this file except in compliance with the License.
 *    You may obtain a copy of the License at
 *
 *       https://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an "AS IS" BASIS,
 *    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *    See the License for the specific language governing permissions and
 *    limitations under the License.
 */
package org.dromara.warm.flow.core.service;

import org.dromara.warm.flow.core.dto.PathWayData;

import java.util.List;
import java.util.Map;

/**
 * 流程图绘制Service接口
 *
 * @author warm
 * @since 2024-12-30
 */
public interface ChartService {

    /**
     * 获取流程开启时的流程图元数据
     *
     * @param pathWayData 办理过程中途径数据，用于渲染流程图
     * @return 流程图元数据json
     */
    String startMetadata(PathWayData pathWayData);

    /**
     * 获取流程运行时的流程图元数据
     *
     * @param pathWayData 办理过程中途径数据，用于渲染流程图
     * @return 流程图元数据json
     */
    String skipMetadata(PathWayData pathWayData);

    /**
     * 获取流程图三原色
     *
     * @param modelValue 流程模型
     */
    List<String> getChartRgb(String modelValue);

    /**
     * 进入新的内置子流程 invocation 时重置容器内部成员节点与连线的运行状态，保留根图进度。
     *
     * @param defJson           当前流程图元数据 JSON
     * @param containerNodeCode 容器节点编码
     * @param memberNodeCodes   容器内部成员节点编码集合
     * @return 重置后的流程图元数据 JSON
     */
    default String enterEmbeddedScope(String defJson, String containerNodeCode, List<String> memberNodeCodes) {
        return defJson;
    }

    /**
     * 重置流程图中全部内置子流程内部节点及内部连线的运行状态为未完成，保留根图进度。
     *
     * @param defJson 当前流程图元数据 JSON
     * @return 重置后的流程图元数据 JSON
     */
    default String resetSubProcessScopes(String defJson) {
        return defJson;
    }

    /**
     * 按指定执行作用域 ID 动态生成该轮 invocation 的运行着色视图，不修改持久化 def_json。
     *
     * @param instanceId  流程实例主键
     * @param executionId 执行作用域主键；为空时按隐式根 execution_id IS NULL 查询
     * @return 该 invocation 的运行图 JSON
     */
    default String chartMetadataByExecution(Long instanceId, Long executionId) {
        throw new UnsupportedOperationException("当前 ChartService 未实现按执行作用域查看运行图");
    }

    /**
     * 运行图附加的 invocation 摘要元数据（供前端切换查看历史/并行作用域）。
     *
     * @param instanceId 流程实例主键
     * @return invocation 摘要列表
     */
    default List<Map<String, Object>> executions(Long instanceId) {
        return List.of();
    }
}
