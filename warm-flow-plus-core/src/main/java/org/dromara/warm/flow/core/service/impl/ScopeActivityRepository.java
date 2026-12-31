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
import org.dromara.warm.flow.core.constant.EventCons;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.orm.dao.FlowEventWaitDao;
import org.dromara.warm.flow.core.orm.dao.FlowTaskDao;
import org.dromara.warm.flow.core.utils.CollUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 执行作用域活动载体仓库。
 * <p>
 * 所有网关汇聚、活动载体聚合与取消统一通过本类按
 * {@code instanceId + executionId + nodeCodes} 查询，绝不复用实例级契约。
 * {@code executionId == null} 严格匹配 {@code execution_id IS NULL} 隐式根兼容记录，
 * 非空则严格匹配对应作用域，二者禁止混用。
 *
 * @author may
 */
final class ScopeActivityRepository {

    /**
     * 判断该等待状态是否仍占用路径（DEAD 也阻塞汇聚，边界守卫不计入）。
     */
    static boolean activeWaitStatus(String status) {
        return EventCons.STATUS_WAITING.equals(status) || EventCons.STATUS_RETRY.equals(status)
            || EventCons.STATUS_RUNNING.equals(status) || EventCons.STATUS_DEAD.equals(status);
    }

    /**
     * 校验同一实例不得混用隐式根（NULL）与真实执行作用域。
     *
     * @param instanceId  流程实例 ID
     * @param executionId 本次操作所属作用域 ID，可为空
     */
    void assertConsistentScopeMode(Long instanceId, Long executionId) {
        if (instanceId == null) {
            return;
        }
        List<ExecutionScope> scopes = FlowEngine.executionScopeService() == null ? Collections.emptyList()
            : FlowEngine.executionScopeService().listByInstanceId(instanceId);
        if (executionId == null) {
            if (CollUtil.isNotEmpty(scopes)) {
                throw new FlowException("同一实例严禁混用隐式根作用域(execution_id IS NULL)与真实执行作用域");
            }
            return;
        }
        if (CollUtil.isEmpty(scopes)) {
            throw new FlowException("实例已绑定真实执行作用域但缺少 flow_execution 记录");
        }
        boolean exists = scopes.stream().anyMatch(scope -> Objects.equals(scope.getId(), executionId));
        if (!exists) {
            throw new FlowException("执行作用域不存在或不属于当前实例: " + executionId);
        }
        List<Task> legacyTasks = taskDao().selectByScope(instanceId, null, null);
        if (CollUtil.isNotEmpty(legacyTasks)) {
            throw new FlowException("同一实例严禁混用真实执行作用域与隐式根(execution_id IS NULL)任务");
        }
    }

    /**
     * 查询当前作用域下的活动待办任务。
     */
    List<Task> activeTasks(Long instanceId, Long executionId, List<String> nodeCodes) {
        assertConsistentScopeMode(instanceId, executionId);
        if (instanceId == null) {
            return Collections.emptyList();
        }
        List<Task> tasks;
        boolean noScopes = FlowEngine.executionScopeService() == null
            || CollUtil.isEmpty(FlowEngine.executionScopeService().listByInstanceId(instanceId));
        if (executionId == null && CollUtil.isNotEmpty(nodeCodes) && noScopes) {
            // 老流程零回归：无任何执行作用域记录时沿用既有实例级按节点查询
            tasks = taskDao().getByInsIdAndNodeCodes(instanceId, nodeCodes);
        } else {
            tasks = taskDao().selectByScope(instanceId, executionId,
                CollUtil.isEmpty(nodeCodes) ? null : nodeCodes);
        }
        return tasks == null ? Collections.emptyList() : tasks;
    }

    /**
     * 查询当前作用域下占用路径的捕获事件等待（包含 DEAD，排除边界守卫等待）。
     */
    List<EventWait> activeEventWaits(Long instanceId, Long executionId, List<String> nodeCodes) {
        assertConsistentScopeMode(instanceId, executionId);
        if (instanceId == null) {
            return Collections.emptyList();
        }
        List<EventWait> waits = eventWaitDao().selectByScope(instanceId, executionId, EventCons.WAIT_KIND_EVENT);
        List<EventWait> result = new ArrayList<>();
        if (waits == null) {
            return result;
        }
        for (EventWait wait : waits) {
            if (wait == null || !activeWaitStatus(wait.getStatus())) {
                continue;
            }
            if (EventType.isBoundary(wait.getEventType())) {
                // 边界守卫等待仅附着于任务/容器，不额外占用路径
                continue;
            }
            if (CollUtil.isNotEmpty(nodeCodes) && !nodeCodes.contains(wait.getNodeCode())) {
                continue;
            }
            result.add(wait);
        }
        return result;
    }

    /**
     * 统计当前 scope 内落在指定前置节点上的路径载体数（任务 + 非边界事件等待 + 本次暂存任务）。
     *
     * @param instanceId   流程实例 ID
     * @param executionId  执行作用域 ID，可为空
     * @param nodeCodes    前置节点编码集合
     * @param stagedTasks  本次操作尚未落库的暂存任务
     * @param excludedTask 需要排除的当前任务 ID，可为空
     * @return 路径载体数量
     */
    int countActiveCarriers(Long instanceId, Long executionId, List<String> nodeCodes,
                            List<Task> stagedTasks, Long excludedTask) {
        if (instanceId == null || CollUtil.isEmpty(nodeCodes)) {
            return 0;
        }
        int count = 0;
        for (Task task : activeTasks(instanceId, executionId, nodeCodes)) {
            if (excludedTask != null && Objects.equals(excludedTask, task.getId())) {
                continue;
            }
            count++;
        }
        count += activeEventWaits(instanceId, executionId, nodeCodes).size();
        if (CollUtil.isNotEmpty(stagedTasks)) {
            for (Task staged : stagedTasks) {
                if (staged == null || !nodeCodes.contains(staged.getNodeCode())) {
                    continue;
                }
                if (!Objects.equals(staged.getExecutionId(), executionId)) {
                    continue;
                }
                if (excludedTask != null && Objects.equals(excludedTask, staged.getId())) {
                    continue;
                }
                count++;
            }
        }
        return count;
    }

    /**
     * 查询某执行作用域下所有活动任务（用于取消/清理）。
     */
    List<Task> allTasks(Long instanceId, Long executionId) {
        return activeTasks(instanceId, executionId, null);
    }

    /**
     * 查询某执行作用域下所有未完成事件等待（含边界守卫，用于取消/清理）。
     */
    List<EventWait> allOpenEventWaits(Long instanceId, Long executionId) {
        if (instanceId == null) {
            return Collections.emptyList();
        }
        assertConsistentScopeMode(instanceId, executionId);
        List<EventWait> waits = eventWaitDao().selectByScope(instanceId, executionId, EventCons.WAIT_KIND_EVENT);
        List<EventWait> result = new ArrayList<>();
        if (waits == null) {
            return result;
        }
        for (EventWait wait : waits) {
            if (wait != null && (EventCons.STATUS_WAITING.equals(wait.getStatus())
                || EventCons.STATUS_RETRY.equals(wait.getStatus())
                || EventCons.STATUS_RUNNING.equals(wait.getStatus()))) {
                result.add(wait);
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private FlowTaskDao<Task> taskDao() {
        return (FlowTaskDao<Task>) FlowEngine.taskService().getDao();
    }

    @SuppressWarnings("unchecked")
    private FlowEventWaitDao<EventWait> eventWaitDao() {
        return (FlowEventWaitDao<EventWait>) FlowEngine.eventWaitService().getDao();
    }
}
