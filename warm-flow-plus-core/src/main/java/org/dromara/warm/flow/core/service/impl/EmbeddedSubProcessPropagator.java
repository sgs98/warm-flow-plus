/*
 *    Copyright 2026, may (1742057357@qq.com).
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
import org.dromara.warm.flow.core.capability.FlowCapabilityRegistry;
import org.dromara.warm.flow.core.constant.EventCons;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.dto.FlowCombine;
import org.dromara.warm.flow.core.dto.PathWayData;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.HisTask;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.entity.User;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.FlowStatus;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.service.event.EventConfig;
import org.dromara.warm.flow.core.spi.Listener;
import org.dromara.warm.flow.core.spi.ListenerVariable;
import org.dromara.warm.flow.core.service.subprocess.EmbeddedSubProcessConfig;
import org.dromara.warm.flow.core.timer.TimerContext;
import org.dromara.warm.flow.core.timer.TimerScheduleStrategies;
import org.dromara.warm.flow.core.utils.AssertUtil;
import org.dromara.warm.flow.core.utils.CollUtil;
import org.dromara.warm.flow.core.utils.ExpressionUtil;
import org.dromara.warm.flow.core.utils.ListenerUtil;
import org.dromara.warm.flow.core.utils.StreamUtils;
import org.dromara.warm.flow.core.utils.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置子流程运行时传播器：容器进入、owner task 创建、边界守卫注册、
 * 内部 END 截获、内部 TERMINATE_END 收口与向直接父作用域恢复。
 *
 * @author may
 */
final class EmbeddedSubProcessPropagator {

    private static final ExecutionScopeCoordinator COORDINATOR = new ExecutionScopeCoordinator();

    /**
     * 内置子流程被父级取消/边界中断时，本作用域内待办的归档说明。
     */
    private static final String SUB_PROCESS_CANCELLED_MESSAGE = "内置子流程已取消，待办自动失效";

    private EmbeddedSubProcessPropagator() {
    }

    static boolean enabledFor(Node node) {
        return FlowCapabilityRegistry.isSubProcessReady() && EmbeddedSubProcessConfig.isDeclared(node);
    }

    /**
     * 准备进入内置子流程容器：创建无办理人 owner task 与 EMBEDDED execution，
     * 注册容器边界守卫，并从容器内部 START 递归准备内部到达节点。
     */
    static void prepareContainer(FlowExecution execution, Node container, String skipType, int depth,
                                 ArrivalPlan plan, Long parentExecutionId) {
        if (!FlowCapabilityRegistry.isSubProcessReady()) {
            throw new FlowException("[" + container.getNodeCode() + "]内置子流程能力未就绪");
        }
        EmbeddedSubProcessConfig config = EmbeddedSubProcessConfig.require(container);
        if (parentExecutionId == null) {
            throw new FlowException("[" + container.getNodeCode() + "]内置子流程必须运行在真实根执行作用域下");
        }
        Task ownerTask = FlowEngine.taskService().addTask(container, execution.instance, execution.definition
            , execution.intent, skipType);
        ownerTask.setPermissionList(new ArrayList<>());
        ownerTask.setExecutionId(parentExecutionId);
        plan.addTask(ownerTask);

        Date now = new Date();
        ExecutionScope embedded = COORDINATOR.newEmbedded(execution.instance.getId(), parentExecutionId
            , ownerTask.getId(), container.getNodeCode(), execution.instance.getTenantId(), now);
        plan.deferCommit(() -> COORDINATOR.persist(embedded));
        plan.deferCommit(() -> registerContainerBoundaryWaits(execution, container, ownerTask, embedded.getId()));
        execution.addPendingContainerStart(container, ownerTask, embedded.getId());

        FlowCombine combine = execution.loadCombineNoDef();
        java.util.Set<String> memberCodes = new java.util.HashSet<>();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Node candidate : combine.getAllNodes()) {
                if (candidate.getScopeNodeCode() != null
                    && (container.getNodeCode().equals(candidate.getScopeNodeCode())
                    || memberCodes.contains(candidate.getScopeNodeCode()))
                    && memberCodes.add(candidate.getNodeCode())) {
                    grew = true;
                }
            }
        }
        execution.instance.setDefJson(FlowEngine.chartService().enterEmbeddedScope(
            execution.instance.getDefJson(), container.getNodeCode(), new ArrayList<>(memberCodes)));
        Node internalStart = findNode(combine, config.getStartNodeCode());
        if (internalStart == null || !NodeType.isStart(internalStart.getNodeType())) {
            throw new FlowException("[" + container.getNodeCode() + "]内置子流程缺少内部开始节点: "
                + config.getStartNodeCode());
        }
        PathWayData pathWayData = new PathWayData()
            .setInsId(execution.instance.getId())
            .setDefId(execution.definition.getId())
            .setSkipType(SkipType.PASS.getKey())
            .setDefJson(execution.instance.getDefJson())
            .setPathWayNodes(new ArrayList<>(Collections.singletonList(internalStart)));
        List<Node> innerNext = FlowEngine.nodeService().getNextNodeList(internalStart, null,
            SkipType.PASS.getKey(), execution.intent.getVariables(), pathWayData, combine);
        pathWayData.getTargetNodes().addAll(innerNext);
        execution.instance.setDefJson(FlowEngine.chartService().skipMetadata(pathWayData));
        if (innerNext.size() > 1) {
            plan.deferCommit(() -> {
                if (!COORDINATOR.split(embedded.getId(), innerNext.size())) {
                    throw new FlowException("执行作用域活动计数更新失败: " + embedded.getId());
                }
            });
        }
        EventArrivalDispatcher.prepareScoped(execution, innerNext, skipType, depth + 1, plan, embedded.getId());
    }

    /**
     * 内部 END 到达计划：不创建待办，提交时原子减当前 embedded execution active_count。
     */
    static void prepareInternalEnd(FlowExecution execution, Node endNode, Long executionId, ArrivalPlan plan) {
        if (executionId == null) {
            throw new FlowException("[" + endNode.getNodeCode() + "]内部结束节点缺少执行作用域");
        }
        plan.deferCommit(() -> handleInternalEnd(execution, endNode, executionId));
    }

    /**
     * 根作用域 END 到达计划：提交时按 ROOT active_count 协议收口。
     */
    static void prepareRootEnd(FlowExecution execution, Node endNode, Long executionId, ArrivalPlan plan) {
        if (executionId != null) {
            plan.deferCommit(() -> handleRootEnd(execution, endNode, executionId));
        }
    }

    static boolean handleRootEnd(FlowExecution execution, Node endNode, Long executionId) {
        ExecutionScopeCoordinator.EndResult result = COORDINATOR.arriveEnd(executionId);
        if (result == ExecutionScopeCoordinator.EndResult.COMPLETED_WON) {
            COORDINATOR.finishScope(executionId, FlowCons.EXEC_STATUS_COMPLETED);
            finishRootInstance(execution, endNode);
            return true;
        }
        return false;
    }

    private static void finishRootInstance(FlowExecution execution, Node endNode) {
        Instance instance = execution.instance;
        Date now = new Date();
        instance.setNodeType(endNode.getNodeType()).setNodeCode(endNode.getNodeCode())
            .setNodeName(endNode.getNodeName())
            .setFlowStatus(FlowStatusMachine.mapper().instanceStatus(FlowStatus.FINISHED))
            .setUpdateTime(now);
        RejectReturnRuntime.clear(instance);
        FlowEngine.eventWaitService().cancelByInstanceIds(Collections.singletonList(instance.getId()));
        FlowEngine.insService().updateById(instance);
    }

    /**
     * 容器 TIMER_BOUNDARY / ERROR_BOUNDARY 中断：先竞争目标 execution ACTIVE -> COMPLETING，
     * 获胜后递归取消后代与同作用域其它守卫，归档 owner task，并以父作用域写入权从边界出口继续。
     */
    static void handleContainerBoundary(FlowExecution execution, EventWait wait, Node boundaryNode,
                                        Node containerNode, String message) {
        Long scopeId = wait.getExecutionId();
        if (scopeId == null || !COORDINATOR.claimInterrupt(scopeId)) {
            // 未取得终结权：当前等待由处理器完成，不得走第二个出口
            return;
        }
        ExecutionScope scope = COORDINATOR.requireScope(scopeId);
        ExecutionScope parent = scope.getParentExecutionId() == null ? null
            : COORDINATOR.requireScope(scope.getParentExecutionId());
        cancelDescendantsAndCarriers(execution, scopeId, wait.getId(), null);
        boolean timer = EventType.TIMER_BOUNDARY.getValue().equals(boundaryNode.getEventType());
        String subProcessSource = timer ? Listener.SUB_PROCESS_TIMEOUT : Listener.SUB_PROCESS_ERROR;
        ListenerUtil.executeStart(execution.contextListener(null, boundaryNode)
            .setExecutionId(scopeId).setSubProcessSource(subProcessSource));
        List<Node> exitNodes = boundaryExitNodes(execution, boundaryNode, scope.getParentExecutionId());
        String resultType = timer ? EventCons.RESULT_TIMEOUT : EventCons.RESULT_ERROR;
        String finalStatus = timer ? FlowCons.EXEC_STATUS_CANCELLED : FlowCons.EXEC_STATUS_ERROR;
        Task ownerTask = archiveOwnerTask(execution, scope, exitNodes, resultType);
        RejectReturnRuntime.clearScope(execution.instance, scopeId);
        COORDINATOR.finishScope(scopeId, finalStatus);
        fireContainerFinish(execution, scope, containerNode, ownerTask, subProcessSource);
        if (parent == null || !FlowCons.EXEC_STATUS_ACTIVE.equals(parent.getStatus())) {
            return;
        }
        resumeFromNodes(execution, parent, exitNodes);
    }

    private static List<Node> boundaryExitNodes(FlowExecution execution, Node boundaryNode, Long parentExecutionId) {
        PathWayData pathWayData = new FlowPathResolver().resolve(execution.instance, parentExecutionId, boundaryNode
            , execution.intent, SkipType.PASS.getKey(), execution.loadCombineNoDef(), List.of(), null);
        pathWayData.setDefId(execution.definition.getId()).setDefJson(execution.instance.getDefJson());
        execution.instance.setDefJson(FlowEngine.chartService().skipMetadata(pathWayData));
        return pathWayData.getTargetNodes();
    }

    /**
     * 内部固定 END / 内部正常结束事件到达：active_count 归零且赢得收口权时归档 owner task 并恢复父作用域。
     */
    static void handleInternalEnd(FlowExecution execution, Node endNode, Long executionId) {
        ExecutionScopeCoordinator.EndResult result = COORDINATOR.arriveEnd(executionId);
        if (result != ExecutionScopeCoordinator.EndResult.COMPLETED_WON) {
            return;
        }
        ExecutionScope scope = COORDINATOR.requireScope(executionId);
        cancelScopeGuards(scope);
        List<Node> exitNodes = parentExitNodes(execution, scope);
        Task ownerTask = archiveOwnerTask(execution, scope, exitNodes, EventCons.RESULT_PASS);
        RejectReturnRuntime.clearScope(execution.instance, executionId);
        COORDINATOR.finishScope(executionId, FlowCons.EXEC_STATUS_COMPLETED);
        fireContainerFinish(execution, scope, findNode(execution.loadCombineNoDef(), scope.getNodeCode())
            , ownerTask, Listener.SUB_PROCESS_PASS);
        resumeParent(execution, scope, exitNodes);
    }

    /**
     * 内置作用域内命中 TERMINATE_END：只终结当前 EMBEDDED execution 及后代，并按普通 PASS 出口恢复父级。
     */
    static void handleInternalTerminate(FlowExecution execution, Node node, Long executionId) {
        ExecutionScopeCoordinator.EndResult result = COORDINATOR.arriveEnd(executionId);
        if (result == ExecutionScopeCoordinator.EndResult.COMPLETED_WON) {
            handleInternalEndAfterWon(execution, executionId, node);
            return;
        }
        if (result == ExecutionScopeCoordinator.EndResult.ARRIVED) {
            // 仍有其它并行路径：TERMINATE_END 语义为立即取消本 scope 其余路径。
            // 当前办理任务保留给办理链归档，避免在本方法中先删后归档导致失败。
            if (COORDINATOR.claimInterrupt(executionId)) {
                cancelDescendantsAndCarriers(execution, executionId, null
                    , execution.task == null ? null : execution.task.getId());
                handleInternalEndAfterWon(execution, executionId, node);
            }
        }
    }

    private static void handleInternalEndAfterWon(FlowExecution execution, Long executionId, Node endNode) {
        ExecutionScope scope = COORDINATOR.requireScope(executionId);
        cancelScopeGuards(scope);
        List<Node> exitNodes = parentExitNodes(execution, scope);
        Task ownerTask = archiveOwnerTask(execution, scope, exitNodes, EventCons.RESULT_PASS);
        RejectReturnRuntime.clearScope(execution.instance, executionId);
        COORDINATOR.finishScope(executionId, FlowCons.EXEC_STATUS_COMPLETED);
        fireContainerFinish(execution, scope, findNode(execution.loadCombineNoDef(), scope.getNodeCode())
            , ownerTask, Listener.SUB_PROCESS_PASS);
        resumeParent(execution, scope, exitNodes);
    }

    private static void cancelDescendantsAndCarriers(FlowExecution execution, Long executionId
        , Long excludedWaitId, Long preservedTaskId) {
        ExecutionScope scope = COORDINATOR.requireScope(executionId);
        Long instanceId = scope.getInstanceId();
        for (ExecutionScope child : FlowEngine.executionScopeService().listByParentExecutionId(executionId)) {
            archiveScopeTasks(collectScopeTreeTasks(instanceId, child.getId()), SUB_PROCESS_CANCELLED_MESSAGE);
            COORDINATOR.cancelTree(child.getId(), FlowCons.EXEC_STATUS_CANCELLED
                , (canceled, ownerTask) -> fireContainerCancel(execution, canceled, ownerTask));
        }
        Date now = new Date();
        eventWaitDao().cancelByExecutionId(instanceId, executionId, now, excludedWaitId);
        List<Task> tasks = taskDao().selectByScope(instanceId, executionId, null);
        List<Task> removable = new ArrayList<>();
        if (CollUtil.isNotEmpty(tasks)) {
            for (Task task : tasks) {
                if (preservedTaskId == null || !preservedTaskId.equals(task.getId())) {
                    removable.add(task);
                }
            }
        }
        archiveScopeTasks(removable, SUB_PROCESS_CANCELLED_MESSAGE);
    }

    private static List<Task> collectScopeTreeTasks(Long instanceId, Long scopeId) {
        List<Task> tasks = new ArrayList<>();
        collectScopeTreeTasks(instanceId, scopeId, tasks);
        return tasks;
    }

    private static void collectScopeTreeTasks(Long instanceId, Long scopeId, List<Task> result) {
        List<Task> direct = taskDao().selectByScope(instanceId, scopeId, null);
        if (CollUtil.isNotEmpty(direct)) {
            result.addAll(direct);
        }
        for (ExecutionScope child : FlowEngine.executionScopeService().listByParentExecutionId(scopeId)) {
            collectScopeTreeTasks(instanceId, child.getId(), result);
        }
    }

    private static void archiveScopeTasks(List<Task> tasks, String message) {
        if (CollUtil.isEmpty(tasks)) {
            return;
        }
        ((TaskServiceImpl) FlowEngine.taskService()).archiveAndRemoveInvalid(tasks, message);
    }

    private static void cancelScopeGuards(ExecutionScope scope) {
        eventWaitDao().cancelByExecutionId(scope.getInstanceId(), scope.getId(), new Date(), null);
    }

    @SuppressWarnings("unchecked")
    private static org.dromara.warm.flow.core.orm.dao.FlowTaskDao<Task> taskDao() {
        return (org.dromara.warm.flow.core.orm.dao.FlowTaskDao<Task>) FlowEngine.taskService().getDao();
    }

    @SuppressWarnings("unchecked")
    private static org.dromara.warm.flow.core.orm.dao.FlowEventWaitDao<EventWait> eventWaitDao() {
        return (org.dromara.warm.flow.core.orm.dao.FlowEventWaitDao<EventWait>)
            FlowEngine.eventWaitService().getDao();
    }

    private static List<Node> parentExitNodes(FlowExecution execution, ExecutionScope scope) {
        Node container = findNode(execution.loadCombineNoDef(), scope.getNodeCode());
        if (container == null) {
            throw new FlowException("内置子流程容器节点不存在: " + scope.getNodeCode());
        }
        PathWayData pathWayData = new FlowPathResolver().resolve(execution.instance, scope.getParentExecutionId()
            , container, execution.intent, SkipType.PASS.getKey(), execution.loadCombineNoDef(), List.of(), null);
        pathWayData.setDefId(execution.definition.getId()).setDefJson(execution.instance.getDefJson());
        execution.instance.setDefJson(FlowEngine.chartService().skipMetadata(pathWayData));
        return pathWayData.getTargetNodes();
    }

    private static Task archiveOwnerTask(FlowExecution execution, ExecutionScope scope, List<Node> exitNodes
        , String resultType) {
        Task owner = FlowEngine.taskService().getById(scope.getOwnerTaskId());
        if (owner == null) {
            return null;
        }
        HisTask history = FlowEngine.hisTaskService().setSkipInsHis(owner, exitNodes, execution.intent
            , SkipType.PASS.getKey());
        history.setExecutionId(owner.getExecutionId());
        history.setExt(mergeSubProcessExt(history.getExt(), scope.getId(), resultType));
        FlowEngine.hisTaskService().save(history);
        List<Long> ids = Collections.singletonList(owner.getId());
        FlowEngine.userService().deleteByTaskIds(ids);
        FlowEngine.taskService().removeById(owner.getId());
        return owner;
    }

    static void firePendingContainerStarts(FlowExecution execution) {
        if (execution == null) {
            return;
        }
        for (FlowExecution.PendingContainerStart start : execution.drainPendingContainerStarts()) {
            fireContainerStart(execution, start.container(), start.ownerTask(), start.executionId());
        }
    }

    private static void fireContainerStart(FlowExecution execution, Node container, Task ownerTask, Long executionId) {
        ListenerVariable variable = execution.contextListener(ownerTask, container)
            .setExecutionId(executionId).setSubProcessSource(Listener.SUB_PROCESS_START);
        ListenerUtil.executeStart(variable);
    }

    private static void fireContainerFinish(FlowExecution execution, ExecutionScope scope, Node container
        , Task ownerTask, String source) {
        if (container == null) {
            return;
        }
        ListenerVariable variable = execution.contextListener(ownerTask, container)
            .setExecutionId(scope.getId()).setSubProcessSource(source);
        ListenerUtil.executeFinish(variable);
    }

    static void fireContainerCancel(FlowExecution execution, ExecutionScope scope, Task ownerTask) {
        if (scope == null || execution == null
            || !FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType())) {
            return;
        }
        fireContainerFinish(execution, scope, findNode(execution.loadCombineNoDef(), scope.getNodeCode())
            , ownerTask, Listener.SUB_PROCESS_CANCEL);
    }

    private static String mergeSubProcessExt(String existing, Long childExecutionId, String resultType) {
        Map<String, Object> root = new LinkedHashMap<>();
        if (StringUtils.isNotEmpty(existing)) {
            try {
                Map<String, Object> parsed = FlowEngine.jsonConvert.strToMap(existing);
                if (parsed != null) {
                    root.putAll(parsed);
                }
            } catch (RuntimeException ignored) {
                // 保留业务 ext 非 JSON 原文，避免合并子流程审计时丢失数据
                root.put("rawExt", existing);
            }
        }
        Map<String, Object> sub = new LinkedHashMap<>();
        sub.put("childExecutionId", childExecutionId);
        sub.put("resultType", resultType);
        root.put("_subProcess", sub);
        return FlowEngine.jsonConvert.objToStr(root);
    }

    private static void resumeParent(FlowExecution execution, ExecutionScope closedScope, List<Node> exitNodes) {
        if (closedScope.getParentExecutionId() == null) {
            return;
        }
        ExecutionScope parent = COORDINATOR.requireScope(closedScope.getParentExecutionId());
        if (!FlowCons.EXEC_STATUS_ACTIVE.equals(parent.getStatus())) {
            return;
        }
        resumeFromNodes(execution, parent, exitNodes);
    }

    private static void resumeFromNodes(FlowExecution execution, ExecutionScope parent, List<Node> exitNodes) {
        List<Node> continueNodes = new ArrayList<>(exitNodes);
        if (parent.getParentExecutionId() == null) {
            Node rootEnd = continueNodes.stream().filter(node -> NodeType.isEnd(node.getNodeType())
                && StringUtils.isEmpty(node.getScopeNodeCode())).findFirst().orElse(null);
            if (rootEnd != null) {
                boolean finished = handleRootEnd(execution, rootEnd, parent.getId());
                continueNodes.remove(rootEnd);
                if (finished) {
                    return;
                }
            }
        }
        if (continueNodes.isEmpty()) {
            return;
        }
        List<Node> nextNodes = continueNodes;
        ArrivalPlan parentPlan = EventArrivalDispatcher.prepareScoped(execution, nextNodes,
            SkipType.PASS.getKey(), parent.getId());
        EventArrivalDispatcher.validateBoundaries(execution, parentPlan.tasks());
        List<Task> parentTasks = parentPlan.tasks();
        EventArrivalDispatcher.commit(parentPlan);
        EventArrivalDispatcher.discardTasksInInactiveScopes(parentTasks, nextNodes);
        ExpressionUtil.evalVariable(parentTasks, execution.intent.getVariables(),
            execution.intent.getNextHandlers(), execution.intent.isNextHandlerAppend());
        if (CollUtil.isNotEmpty(parentTasks)) {
            ListenerUtil.executeAssignment(execution.contextListener(null, execution.nowNode
                , nextNodes, parentTasks));
        }
        List<User> users = FlowEngine.userService().taskAddUsers(parentTasks);
        FlowEngine.taskService().setInsFinishInfo(execution.instance, parentTasks, execution.intent.getVariables());
        FlowEngine.taskService().saveBatch(parentTasks);
        FlowEngine.userService().saveBatch(users);
        CopyAdvancer.copyOnArrival(parentTasks, execution.instance, execution.intent);
        if (execution.task == null) {
            // 事件 / 边界触发无当前待办归档，直接推进父作用域自动节点与定义级自动审批
            advanceResumed(execution, parent.getId(), nextNodes, parentTasks);
        } else {
            // 当前为内置子流程内部待办办理链：必须等当前任务归档后再推进父作用域，
            // 否则嵌套推进的 handUndoneTask 会提前删除当前任务。
            execution.addResumedBranch(parent.getId(), nextNodes, parentTasks);
        }
        FlowEngine.insService().updateById(execution.instance);
        firePendingContainerStarts(execution);
        ListenerUtil.endCreateListener(execution.contextListener(null, execution.nowNode, nextNodes, parentTasks));
    }

    /**
     * 推进子流程恢复后父作用域新建待办的自动节点与定义级自动审批。
     *
     * @param execution 流程执行聚合
     * @param scopeId   父执行作用域 ID
     * @param nextNodes 父作用域目标节点
     * @param tasks     已落库的父作用域待办
     */
    static void advanceResumed(FlowExecution execution, Long scopeId, List<Node> nextNodes, List<Task> tasks) {
        FlowExecution scoped = execution.withScope(scopeId);
        advanceResumedScoped(scoped, nextNodes, tasks);
        for (FlowExecution.ResumedBranch branch : scoped.drainResumedBranches()) {
            advanceResumed(scoped, branch.executionId(), branch.nextNodes(), branch.tasks());
        }
        execution.instance = scoped.instance;
    }

    private static void advanceResumedScoped(FlowExecution scoped, List<Node> nextNodes, List<Task> tasks) {
        List<Task> autoCreatedTasks = new AutoNodeAdvancer(new FlowPathResolver())
            .advance(scoped, nextNodes, tasks);
        List<Task> autoPassCandidates = new ArrayList<>();
        if (CollUtil.isNotEmpty(tasks)) {
            autoPassCandidates.addAll(tasks);
        }
        if (CollUtil.isNotEmpty(autoCreatedTasks)) {
            autoPassCandidates.addAll(autoCreatedTasks);
        }
        Instance latest = new AutoPassAdvancer().advance(scoped, autoPassCandidates);
        if (latest != null) {
            scoped.instance = latest;
        }
    }

    private static void registerContainerBoundaryWaits(FlowExecution execution, Node container, Task ownerTask
        , Long embeddedExecutionId) {
        List<Node> boundaries = StreamUtils.filter(execution.loadCombineNoDef().getAllNodes()
            , node -> EventType.isBoundary(node.getEventType())
                && container.getNodeCode().equals(node.getAttachedToNodeCode()));
        if (CollUtil.isEmpty(boundaries)) {
            return;
        }
        Date now = new Date();
        for (Node boundary : boundaries) {
            EventConfig config = EventConfig.parse(boundary.getNodeConfig());
            EventWait wait = FlowEngine.newEventWait();
            FlowEngine.dataFillHandler().idFill(wait);
            wait.setDefinitionId(execution.instance.getDefinitionId())
                .setInstanceId(execution.instance.getId())
                .setExecutionId(embeddedExecutionId)
                .setWaitKind(EventCons.WAIT_KIND_EVENT)
                .setNodeCode(boundary.getNodeCode())
                .setEventType(boundary.getEventType())
                .setEventName(boundary.getEventName())
                .setAttachedTaskId(ownerTask.getId())
                .setStatus(EventCons.STATUS_WAITING)
                .setRetryCount(0)
                .setRepeatCount(0)
                .setVersion(0)
                .setCreateTime(now)
                .setUpdateTime(now)
                .setTenantId(execution.instance.getTenantId());
            if (EventType.TIMER_BOUNDARY.getValue().equals(boundary.getEventType())) {
                AssertUtil.isTrue(!config.hasTimer(), org.dromara.warm.flow.core.constant.ExceptionCons.TIMER_EVENT_NO_CONFIG);
                Date nextTriggerAt = TimerScheduleStrategies.nextTriggerAt(config.getTimerType()
                    , new TimerContext()
                        .setPreviousTriggerAt(null)
                        .setCurrentTime(now)
                        .setTriggerInterval(config.getTimerValue())
                        .setTimezone(config.getTimezone())
                        .setRepeatCount(0));
                wait.setTriggerType(config.getTimerType())
                    .setTriggerInterval(config.getTimerValue())
                    .setTimezone(config.getTimezone())
                    .setMaxRepeatCount(config.getMaxCount())
                    .setNextTriggerAt(nextTriggerAt);
            }
            FlowEngine.eventWaitService().save(wait);
        }
    }

    static Node findNode(FlowCombine combine, String nodeCode) {
        if (combine == null || nodeCode == null) {
            return null;
        }
        return StreamUtils.filterOne(combine.getAllNodes(), node -> nodeCode.equals(node.getNodeCode()));
    }
}
