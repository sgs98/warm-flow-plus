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
package org.dromara.warm.flow.core.service.impl;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.constant.EventCons;
import org.dromara.warm.flow.core.dto.DefJson;
import org.dromara.warm.flow.core.dto.NodeJson;
import org.dromara.warm.flow.core.dto.PathWayData;
import org.dromara.warm.flow.core.dto.SkipJson;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.HisTask;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.entity.Skip;
import org.dromara.warm.flow.core.enums.ChartStatus;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.enums.TaskStatus;
import org.dromara.warm.flow.core.service.ChartService;
import org.dromara.warm.flow.core.utils.CollUtil;
import org.dromara.warm.flow.core.utils.ObjectUtil;
import org.dromara.warm.flow.core.utils.StreamUtils;
import org.dromara.warm.flow.core.utils.StringUtils;

import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 流程图状态元数据服务实现。
 *
 * <p>根据实际流转路径更新设计快照中的节点、连线状态，并将结果序列化后保存到流程实例或返回给调用方。</p>
 *
 * @author warm
 * @since 2024-12-30
 */
public class ChartServiceImpl implements ChartService {

    /**
     * 生成流程启动后的首份流程图元数据。
     *
     * <p>未经过的元素初始化为未完成，已经过的路径标记为完成，当前目标节点标记为待办；结束节点直接标记为完成。</p>
     *
     * @param pathWayData 启动阶段收集的定义ID、经过路径和目标节点
     * @return 带运行状态的流程设计 JSON
     */
    @Override
    public String startMetadata(PathWayData pathWayData) {

        DefJson defJson = FlowEngine.defService().queryDesign(pathWayData.getDefId());
        List<NodeJson> nodeList = defJson.getNodeList();

        Map<String, NodeJson> nodeMap = StreamUtils.toMap(nodeList, NodeJson::getNodeCode
            , node -> node.setStatus(ChartStatus.NOT_DONE.getKey()));
        Map<String, SkipJson> skipMap = nodeList.stream().map(NodeJson::getSkipList).flatMap(List::stream)
            .collect(Collectors.toMap(this::getSkipKey, skip -> skip.setStatus(ChartStatus.NOT_DONE.getKey())));

        pathWayData.getPathWayNodes().forEach(node -> nodeMap.get(node.getNodeCode()).setStatus(ChartStatus.DONE.getKey()));
        pathWayData.getPathWaySkips().forEach(skip -> skipMap.get(getSkipKey(skip)).setStatus(ChartStatus.DONE.getKey()));
        // 固定 START 节点语义上必然已经过：定时/消息启动的路径从启动事件节点开始，
        // 不含 START 节点，这里统一标记为已完成，避免流程图上开始节点永远显示「未完成」
        nodeList.stream().filter(node -> NodeType.isStart(node.getNodeType()))
            .forEach(node -> nodeMap.get(node.getNodeCode()).setStatus(ChartStatus.DONE.getKey()));
        // START 节点的出口连线在实例创建时同样必然已经过，一并标记
        nodeList.stream().filter(node -> NodeType.isStart(node.getNodeType()))
            .map(NodeJson::getSkipList).flatMap(List::stream)
            .forEach(skip -> skipMap.get(getSkipKey(skip)).setStatus(ChartStatus.DONE.getKey()));
        pathWayData.getTargetNodes().forEach(node -> nodeMap.get(node.getNodeCode()).setStatus(
            NodeType.isEnd(node.getNodeType()) ? ChartStatus.DONE.getKey() : ChartStatus.TO_DO.getKey()
        ));

        return FlowEngine.jsonConvert.objToStr(defJson);
    }

    /**
     * 在已有流程图快照上合并一次任务流转结果。
     *
     * <p>通过时推进完成路径，驳回时重置回退路径及其后续分支，避免流程图继续显示已失效的待办状态。</p>
     *
     * @param pathWayData 本次流转的实例ID、跳转类型、经过路径和目标节点
     * @return 更新后的流程图元数据 JSON
     */
    @Override
    public String skipMetadata(PathWayData pathWayData) {
        Instance instance = FlowEngine.insService().getById(pathWayData.getInsId());
        // 优先使用调用方内存中的最新快照：事件分派发生在实例持久化之前，
        // 回库加载会拿到未含本次更新的旧 defJson，把已办理节点覆盖回「未完成」
        String baseDefJson = StringUtils.isNotEmpty(pathWayData.getDefJson())
            ? pathWayData.getDefJson() : instance.getDefJson();
        DefJson defJson = FlowEngine.jsonConvert.strToBean(baseDefJson, DefJson.class);

        List<NodeJson> nodeList = defJson.getNodeList();
        List<SkipJson> skipList = StreamUtils.toListAll(defJson.getNodeList(), NodeJson::getSkipList);
        Map<String, NodeJson> nodeMap = StreamUtils.toMap(nodeList, NodeJson::getNodeCode, node -> node);
        Map<String, SkipJson> skipMap = StreamUtils.toMap(skipList, this::getSkipKey, skip -> skip);

        pathWayData.getPathWayNodes().forEach(node -> {
            NodeJson nodeJson = nodeMap.get(node.getNodeCode());
            if (SkipType.isPass(pathWayData.getSkipType())) {
                nodeJson.setStatus(ChartStatus.DONE.getKey());
                if (EventType.isBoundary(node.getEventType()) && Boolean.TRUE.equals(node.getInterrupting())) {
                    finishInterruptedScope(nodeMap, node.getAttachedToNodeCode());
                }
            } else if (SkipType.isReject(pathWayData.getSkipType())) {
                nodeJson.setStatus(ChartStatus.NOT_DONE.getKey());
            }
        });
        pathWayData.getPathWaySkips().forEach(skip -> {
            SkipJson skipJson = skipMap.get(getSkipKey(skip));
            if (SkipType.isPass(pathWayData.getSkipType())) {
                skipJson.setStatus(ChartStatus.DONE.getKey());
            } else if (SkipType.isReject(pathWayData.getSkipType())) {
                skipJson.setStatus(ChartStatus.NOT_DONE.getKey());
            }
        });
        pathWayData.getTargetNodes().forEach(node -> {
            NodeJson nodeJson = nodeMap.get(node.getNodeCode());
            if (NodeType.isEnd(node.getNodeType())) {
                nodeJson.setStatus(ChartStatus.DONE.getKey());
            } else {
                nodeJson.setStatus(ChartStatus.TO_DO.getKey());
            }
        });

        if (SkipType.isReject(pathWayData.getSkipType())) {
            Map<String, List<SkipJson>> skipNextMap = StreamUtils.groupByKeyFilter(skip ->
                !SkipType.isReject(skip.getSkipType()), skipList, SkipJson::getNowNodeCode);
            pathWayData.getTargetNodes().forEach(node -> rejectReset(node.getNodeCode(), skipNextMap, nodeMap));
        }

        // 内部 END 只结束当前分支，外层并行待办仍然有效。
        if (pathWayData.getTargetNodes().stream().anyMatch(node -> NodeType.isEnd(node.getNodeType())
            && StringUtils.isEmpty(node.getScopeNodeCode()))) {
            nodeList.stream().filter(node -> ChartStatus.isToDo(node.getStatus()))
                .forEach(node -> node.setStatus(ChartStatus.NOT_DONE.getKey()));
        }

        return FlowEngine.jsonConvert.objToStr(defJson);
    }

    /** 中断只结束宿主及其嵌套子树的待办着色，不改动未经过的节点和其他并行分支。 */
    private void finishInterruptedScope(Map<String, NodeJson> nodes, String ownerCode) {
        if (StringUtils.isEmpty(ownerCode)) {
            return;
        }
        for (NodeJson node : nodes.values()) {
            if (!ChartStatus.isToDo(node.getStatus())) {
                continue;
            }
            NodeJson cursor = node;
            // 按直接所属容器向上查找；限制步数，避免异常快照中的循环引用。
            for (int i = 0; cursor != null && i < nodes.size(); i++) {
                if (ownerCode.equals(cursor.getNodeCode())) {
                    node.setStatus(ChartStatus.DONE.getKey());
                    break;
                }
                cursor = nodes.get(cursor.getScopeNodeCode());
            }
        }
    }

    @Override
    public String enterEmbeddedScope(String defJson, String containerNodeCode, List<String> memberNodeCodes) {
        if (StringUtils.isEmpty(defJson) || FlowEngine.jsonConvert == null) {
            return defJson;
        }
        DefJson def = FlowEngine.jsonConvert.strToBean(defJson, DefJson.class);
        if (def == null || CollUtil.isEmpty(def.getNodeList())) {
            return defJson;
        }
        Set<String> members = new HashSet<>();
        if (memberNodeCodes != null) {
            members.addAll(memberNodeCodes);
        }
        for (NodeJson node : def.getNodeList()) {
            if (node != null && containerNodeCode != null && containerNodeCode.equals(node.getScopeNodeCode())) {
                members.add(node.getNodeCode());
            }
        }
        for (NodeJson node : def.getNodeList()) {
            if (node == null) {
                continue;
            }
            if (members.contains(node.getNodeCode())) {
                node.setStatus(ChartStatus.NOT_DONE.getKey());
                if (node.getSkipList() != null) {
                    for (SkipJson skip : node.getSkipList()) {
                        if (skip != null && members.contains(skip.getNextNodeCode())) {
                            skip.setStatus(ChartStatus.NOT_DONE.getKey());
                        }
                    }
                }
            }
            if (containerNodeCode != null && containerNodeCode.equals(node.getNodeCode())) {
                node.setStatus(ChartStatus.TO_DO.getKey());
            }
        }
        return FlowEngine.jsonConvert.objToStr(def);
    }

    @Override
    public String resetSubProcessScopes(String defJson) {
        if (StringUtils.isEmpty(defJson) || FlowEngine.jsonConvert == null) {
            return defJson;
        }
        DefJson def = FlowEngine.jsonConvert.strToBean(defJson, DefJson.class);
        if (def == null || CollUtil.isEmpty(def.getNodeList())) {
            return defJson;
        }
        Set<String> scopedNodes = new HashSet<>();
        for (NodeJson node : def.getNodeList()) {
            if (node != null && StringUtils.isNotEmpty(node.getScopeNodeCode())) {
                scopedNodes.add(node.getNodeCode());
            }
        }
        if (scopedNodes.isEmpty()) {
            return defJson;
        }
        for (NodeJson node : def.getNodeList()) {
            if (node == null || !scopedNodes.contains(node.getNodeCode())) {
                continue;
            }
            node.setStatus(ChartStatus.NOT_DONE.getKey());
            if (node.getSkipList() != null) {
                for (SkipJson skip : node.getSkipList()) {
                    if (skip != null && scopedNodes.contains(skip.getNextNodeCode())) {
                        skip.setStatus(ChartStatus.NOT_DONE.getKey());
                    }
                }
            }
        }
        return FlowEngine.jsonConvert.objToStr(def);
    }

    @Override
    public String chartMetadataByExecution(Long instanceId, Long executionId) {
        Instance instance = FlowEngine.insService().getById(instanceId);
        if (instance == null) {
            throw new org.dromara.warm.flow.core.exception.FlowException("流程实例不存在: " + instanceId);
        }
        DefJson def = FlowEngine.defService().queryDesign(instance.getDefinitionId());
        Map<String, NodeJson> nodeMap = new HashMap<>();
        for (NodeJson node : def.getNodeList()) {
            node.setStatus(ChartStatus.NOT_DONE.getKey());
            nodeMap.put(node.getNodeCode(), node);
            if (node.getSkipList() != null) {
                for (SkipJson skip : node.getSkipList()) {
                    skip.setStatus(ChartStatus.NOT_DONE.getKey());
                }
            }
        }
        List<HisTask> histories = FlowEngine.hisTaskService().list(FlowEngine.newHisTask()
            .setInstanceId(instanceId));
        for (HisTask history : histories) {
            if (!Objects.equals(history.getExecutionId(), executionId)) {
                continue;
            }
            NodeJson node = nodeMap.get(history.getNodeCode());
            if (node != null) {
                node.setStatus(ChartStatus.DONE.getKey());
            }
            if (StringUtils.isEmpty(history.getTargetNodeCode())) {
                continue;
            }
            Set<String> targets = new HashSet<>(Arrays.asList(history.getTargetNodeCode().split(",")));
            for (String targetCode : targets) {
                NodeJson target = nodeMap.get(targetCode.trim());
                if (target != null) {
                    target.setStatus(ChartStatus.DONE.getKey());
                }
            }
            if (node != null && node.getSkipList() != null) {
                for (SkipJson skip : node.getSkipList()) {
                    if (skip != null && targets.contains(skip.getNextNodeCode())) {
                        skip.setStatus(ChartStatus.DONE.getKey());
                    }
                }
            }
        }
        // 同一轮内的历史目标、退回重办节点也可能是当前待办，活动状态最后覆盖。
        for (Task task : FlowEngine.taskService().getByInsId(instanceId)) {
            if (Objects.equals(task.getExecutionId(), executionId)
                && !TaskStatus.PASS.getKey().equals(task.getFlowStatus())) {
                NodeJson node = nodeMap.get(task.getNodeCode());
                if (node != null) {
                    node.setStatus(ChartStatus.TO_DO.getKey());
                }
            }
        }
        for (EventWait wait : FlowEngine.eventWaitService().list(FlowEngine.newEventWait().setInstanceId(instanceId))) {
            if (Objects.equals(wait.getExecutionId(), executionId) && EventType.isCatch(wait.getEventType())
                && (wait.getWaitKind() == null || EventCons.WAIT_KIND_EVENT.equals(wait.getWaitKind()))
                && ScopeActivityRepository.activeWaitStatus(wait.getStatus())) {
                NodeJson node = nodeMap.get(wait.getNodeCode());
                if (node != null) {
                    node.setStatus(ChartStatus.TO_DO.getKey());
                }
            }
        }
        return FlowEngine.jsonConvert.objToStr(def);
    }

    @Override
    public List<Map<String, Object>> executions(Long instanceId) {
        if (instanceId == null || FlowEngine.executionScopeService() == null) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (ExecutionScope scope : FlowEngine.executionScopeService().listByInstanceId(instanceId)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", scope.getId());
            // 保留 Java 调用方使用的 Long，浏览器用字符串避免雪花 ID 丢失精度。
            item.put("idStr", Objects.toString(scope.getId(), null));
            item.put("instanceId", scope.getInstanceId());
            item.put("parentExecutionId", scope.getParentExecutionId());
            item.put("ownerTaskId", scope.getOwnerTaskId());
            item.put("nodeCode", scope.getNodeCode());
            item.put("executionType", scope.getExecutionType());
            item.put("status", scope.getStatus());
            item.put("activeCount", scope.getActiveCount());
            item.put("version", scope.getVersion());
            item.put("createTime", scope.getCreateTime());
            item.put("updateTime", scope.getUpdateTime());
            result.add(item);
        }
        return result;
    }

    /**
     * 获取指定流程图配色模型对应的三种状态颜色。
     *
     * @param modelValue 配色模型标识
     * @return 按已完成、待办、未完成顺序排列的 RGB 字符串
     */
    @Override
    public List<String> getChartRgb(String modelValue) {
        List<String> chartStatusColor = new ArrayList<>();
        Color done = ChartStatus.getDone(modelValue);
        chartStatusColor.add(done.getRed() + "," + done.getGreen() + "," + done.getBlue());
        Color toDo = ChartStatus.getToDo(modelValue);
        chartStatusColor.add(toDo.getRed() + "," + toDo.getGreen() + "," + toDo.getBlue());
        Color notDone = ChartStatus.getNotDone(modelValue);
        chartStatusColor.add(notDone.getRed() + "," + notDone.getGreen() + "," + notDone.getBlue());
        return chartStatusColor;
    }

    /**
     * 使用连线的起点、类型、条件和终点构造设计快照中的唯一匹配键。
     *
     * @param skip 设计快照中的连线
     * @return 连线唯一匹配键
     */
    private String getSkipKey(SkipJson skip) {
        return StringUtils.join(new String[]{
            skip.getNowNodeCode(),
            skip.getSkipType(),
            skip.getSkipCondition(),
            skip.getNextNodeCode()}, ":");
    }

    /**
     * 使用运行期连线的起点、类型、条件和终点构造唯一匹配键。
     *
     * @param skip 运行期连线
     * @return 连线唯一匹配键
     */
    private String getSkipKey(Skip skip) {
        return StringUtils.join(new String[]{
            skip.getNowNodeCode(),
            skip.getSkipType(),
            skip.getSkipCondition(),
            skip.getNextNodeCode()}, ":");
    }

    /**
     * 从驳回目标开始递归重置后续非驳回路径，清除已不再有效的完成或待办状态。
     *
     * @param nodeCode    当前递归节点编码
     * @param skipNextMap 按起点分组的后续连线
     * @param nodeMap     按节点编码索引的设计节点
     */
    private void rejectReset(String nodeCode, Map<String, List<SkipJson>> skipNextMap, Map<String, NodeJson> nodeMap) {
        List<SkipJson> oneNextSkips = skipNextMap.get(nodeCode);
        if (CollUtil.isNotEmpty(oneNextSkips)) {
            oneNextSkips.forEach(oneNextSkip -> {
                if (ObjectUtil.isNotNull(oneNextSkip) && !ChartStatus.isNotDone(oneNextSkip.getStatus())) {
                    oneNextSkip.setStatus(ChartStatus.NOT_DONE.getKey());
                    NodeJson nodeJson = nodeMap.get(oneNextSkip.getNextNodeCode());
                    if (ObjectUtil.isNotNull(nodeJson) && !ChartStatus.isNotDone(nodeJson.getStatus())) {
                        nodeJson.setStatus(ChartStatus.NOT_DONE.getKey());
                        rejectReset(nodeJson.getNodeCode(), skipNextMap, nodeMap);
                    }
                }
            });
        }
    }
}
