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
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.orm.dao.FlowEventWaitDao;
import org.dromara.warm.flow.core.orm.dao.FlowTaskDao;
import org.dromara.warm.flow.core.service.ExecutionScopeService;
import org.dromara.warm.flow.core.utils.CollUtil;
import org.dromara.warm.flow.core.utils.StreamUtils;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * 执行作用域协调器：负责 ROOT / EMBEDDED 创建、active_count 路径原子计数、
 * 归零后的 {@code ACTIVE -> COMPLETING} 收口竞争以及递归取消。
 *
 * @author may
 */
final class ExecutionScopeCoordinator {

    private static final int MAX_CAS_RETRIES = 32;
    private static final int MAX_EMBEDDED_DEPTH = 10;

    /**
     * 当前事务/到达计划中已构造尚未提交的嵌套作用域（支持多层内置容器在提交前构建父子链）。
     */
    private static final ThreadLocal<Map<Long, ExecutionScope>> PENDING_SCOPES =
        ThreadLocal.withInitial(LinkedHashMap::new);

    static void resetPending() {
        PENDING_SCOPES.remove();
    }

    private ExecutionScope lookupScope(Long scopeId) {
        ExecutionScope scope = service().getById(scopeId);
        if (scope == null) {
            scope = PENDING_SCOPES.get().get(scopeId);
        }
        return scope;
    }

    /**
     * 到达 END / 取消时原子减计数的结果。
     */
    enum EndResult {
        /**
         * 本分支已减计数但作用域仍有其它活动路径。
         */
        ARRIVED,
        /**
         * 本次调用将计数减到 0 并赢得 ACTIVE -> COMPLETING。
         */
        COMPLETED_WON,
        /**
         * 作用域已非 ACTIVE（并发收口 / 取消）。
         */
        LOST
    }

    ExecutionScope createRoot(Long instanceId, String tenantId, Date now) {
        if (instanceId == null) {
            throw new FlowException("创建根执行作用域缺少实例ID");
        }
        Date ts = now == null ? new Date() : now;
        ExecutionScope scope = FlowEngine.newExecutionScope();
        FlowEngine.dataFillHandler().idFill(scope);
        scope.setInstanceId(instanceId)
            .setParentExecutionId(null)
            .setOwnerTaskId(null)
            .setNodeCode(null)
            .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT)
            .setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1)
            .setVersion(0)
            .setCreateTime(ts)
            .setUpdateTime(ts)
            .setTenantId(tenantId);
        if (!service().save(scope)) {
            throw new FlowException("创建根执行作用域失败");
        }
        return scope;
    }

    ExecutionScope createEmbedded(Long instanceId, Long parentExecutionId, Long ownerTaskId,
                                  String containerNodeCode, String tenantId, Date now) {
        ExecutionScope scope = newEmbedded(instanceId, parentExecutionId, ownerTaskId,
            containerNodeCode, tenantId, now);
        persist(scope);
        return scope;
    }

    /**
     * 构造尚未落库的内置子流程作用域（分配主键并校验父作用域与最大深度），供到达计划在提交阶段统一持久化。
     */
    ExecutionScope newEmbedded(Long instanceId, Long parentExecutionId, Long ownerTaskId,
                               String containerNodeCode, String tenantId, Date now) {
        if (instanceId == null || parentExecutionId == null || ownerTaskId == null
            || containerNodeCode == null || containerNodeCode.isEmpty()) {
            throw new FlowException("创建内置子流程作用域参数不完整");
        }
        ExecutionScope parent = lookupScope(parentExecutionId);
        if (parent == null) {
            throw new FlowException("父执行作用域不存在: " + parentExecutionId);
        }
        if (!FlowCons.EXEC_STATUS_ACTIVE.equals(parent.getStatus())) {
            throw new FlowException("父执行作用域非活动状态，不能进入内置子流程: " + parentExecutionId);
        }
        int depth = depthOf(parentExecutionId) + 1;
        if (depth > MAX_EMBEDDED_DEPTH) {
            throw new FlowException("内置子流程嵌套超过最大深度限制: " + MAX_EMBEDDED_DEPTH);
        }
        Date ts = now == null ? new Date() : now;
        ExecutionScope scope = FlowEngine.newExecutionScope();
        FlowEngine.dataFillHandler().idFill(scope);
        scope.setInstanceId(instanceId)
            .setParentExecutionId(parentExecutionId)
            .setOwnerTaskId(ownerTaskId)
            .setNodeCode(containerNodeCode)
            .setExecutionType(FlowCons.EXECUTION_TYPE_EMBEDDED)
            .setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1)
            .setVersion(0)
            .setCreateTime(ts)
            .setUpdateTime(ts)
            .setTenantId(tenantId);
        PENDING_SCOPES.get().put(scope.getId(), scope);
        return scope;
    }

    void persist(ExecutionScope scope) {
        if (!service().save(scope)) {
            throw new FlowException("创建内置子流程执行作用域失败");
        }
        PENDING_SCOPES.get().remove(scope.getId());
        if (PENDING_SCOPES.get().isEmpty()) {
            PENDING_SCOPES.remove();
        }
    }

    ExecutionScope requireScope(Long scopeId) {
        if (scopeId == null) {
            throw new FlowException("执行作用域ID不能为空");
        }
        ExecutionScope scope = service().getById(scopeId);
        if (scope == null) {
            throw new FlowException("执行作用域不存在: " + scopeId);
        }
        return scope;
    }

    /**
     * 计算指定作用域在实例内的层级深度（ROOT=0，其直接 EMBEDDED=1）。
     */
    int depthOf(Long scopeId) {
        int depth = 0;
        Long cursor = scopeId;
        int guard = 0;
        while (cursor != null) {
            if (++guard > 128) {
                throw new FlowException("执行作用域父子链存在环");
            }
            ExecutionScope scope = lookupScope(cursor);
            if (scope == null) {
                throw new FlowException("执行作用域不存在: " + cursor);
            }
            cursor = scope.getParentExecutionId();
            if (cursor != null) {
                depth++;
            }
        }
        if (guard > 128) {
            throw new FlowException("执行作用域父子链超过上限");
        }
        return depth;
    }

    /**
     * 并行/包容拆分：新增 N 条路径时 active_count 增加 N-1。
     */
    boolean split(Long scopeId, int newBranchCount) {
        int delta = Math.max(0, newBranchCount) - 1;
        return delta <= 0 || adjust(scopeId, delta);
    }

    /**
     * 按路径变化量原子调整 active_count（带有限 CAS 重试）。
     */
    boolean adjust(Long scopeId, int delta) {
        if (delta == 0) {
            return true;
        }
        for (int i = 0; i < MAX_CAS_RETRIES; i++) {
            ExecutionScope scope = service().getById(scopeId);
            if (scope == null) {
                return false;
            }
            if (!FlowCons.EXEC_STATUS_ACTIVE.equals(scope.getStatus())) {
                return false;
            }
            int version = scope.getVersion() == null ? 0 : scope.getVersion();
            if (service().adjustActiveCount(scopeId, version, delta, new Date())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 一条路径到达当前作用域 END：原子减 1，归零时竞争 ACTIVE -> COMPLETING。
     */
    EndResult arriveEnd(Long scopeId) {
        for (int i = 0; i < MAX_CAS_RETRIES; i++) {
            ExecutionScope scope = service().getById(scopeId);
            if (scope == null) {
                return EndResult.LOST;
            }
            if (!FlowCons.EXEC_STATUS_ACTIVE.equals(scope.getStatus())) {
                return EndResult.LOST;
            }
            int version = scope.getVersion() == null ? 0 : scope.getVersion();
            int count = scope.getActiveCount() == null ? 0 : scope.getActiveCount();
            if (count <= 0) {
                return EndResult.LOST;
            }
            if (!service().adjustActiveCount(scopeId, version, -1, new Date())) {
                continue;
            }
            if (count - 1 > 0) {
                return EndResult.ARRIVED;
            }
            // 归零：立即竞争收口权，失败说明已被其它路径/取消接管
            if (service().transitionStatus(scopeId, FlowCons.EXEC_STATUS_ACTIVE,
                FlowCons.EXEC_STATUS_COMPLETING, version + 1, new Date())) {
                return EndResult.COMPLETED_WON;
            }
            return EndResult.LOST;
        }
        return EndResult.LOST;
    }

    /**
     * 收口后将 COMPLETING 标记为终态（COMPLETED / ERROR / CANCELLED）。
     */
    boolean finishScope(Long scopeId, String finalStatus) {
        for (int i = 0; i < MAX_CAS_RETRIES; i++) {
            ExecutionScope scope = service().getById(scopeId);
            if (scope == null) {
                return false;
            }
            if (Objects.equals(scope.getStatus(), finalStatus)) {
                return true;
            }
            if (!FlowCons.EXEC_STATUS_COMPLETING.equals(scope.getStatus())) {
                return false;
            }
            int version = scope.getVersion() == null ? 0 : scope.getVersion();
            if (service().transitionTerminal(scopeId, FlowCons.EXEC_STATUS_COMPLETING, finalStatus,
                version, new Date())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 将 ACTIVE 作用域竞争为 COMPLETING（错误/超时/取消中断前置条件）。
     */
    boolean claimInterrupt(Long scopeId) {
        return claimFrom(scopeId, FlowCons.EXEC_STATUS_ACTIVE);
    }

    private boolean claimFrom(Long scopeId, String fromStatus) {
        for (int i = 0; i < MAX_CAS_RETRIES; i++) {
            ExecutionScope scope = service().getById(scopeId);
            if (scope == null || !fromStatus.equals(scope.getStatus())) {
                return false;
            }
            int version = scope.getVersion() == null ? 0 : scope.getVersion();
            if (service().transitionStatus(scopeId, fromStatus,
                FlowCons.EXEC_STATUS_COMPLETING, version, new Date())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 进入整作用域替换态 ACTIVE -> RECONFIGURING。
     */
    boolean enterReconfiguring(Long scopeId) {
        for (int i = 0; i < MAX_CAS_RETRIES; i++) {
            ExecutionScope scope = service().getById(scopeId);
            if (scope == null || !FlowCons.EXEC_STATUS_ACTIVE.equals(scope.getStatus())) {
                return false;
            }
            int version = scope.getVersion() == null ? 0 : scope.getVersion();
            if (service().enterReconfiguring(scopeId, version, new Date())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 退出替换态并一次性写入新 active_count。
     */
    boolean exitReconfiguring(Long scopeId, int newActiveCount) {
        for (int i = 0; i < MAX_CAS_RETRIES; i++) {
            ExecutionScope scope = service().getById(scopeId);
            if (scope == null || !FlowCons.EXEC_STATUS_RECONFIGURING.equals(scope.getStatus())) {
                return false;
            }
            int version = scope.getVersion() == null ? 0 : scope.getVersion();
            if (service().exitReconfiguring(scopeId, version, newActiveCount, new Date())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 从指定作用域递归取消整棵后代子树（最深子级优先），并取消其等待、清理任务。
     * ROOT 或任意中间作用域均可作为入口。
     *
     * @param rootScopeId 起始作用域 ID
     * @param finalStatus 取消终态（CANCELLED / ERROR）
     * @return 是否有作用域从活动态被实际取消
     */
    boolean cancelTree(Long rootScopeId, String finalStatus) {
        return cancelTree(rootScopeId, finalStatus, null);
    }

    /**
     * 从指定作用域递归取消整棵后代子树，并在每个作用域成功进入终态后回调。
     *
     * @param rootScopeId   起始作用域 ID
     * @param finalStatus   取消终态（CANCELLED / ERROR）
     * @param onCancelled   成功取消后的回调，可为空
     * @return 是否有作用域从活动态被实际取消
     */
    boolean cancelTree(Long rootScopeId, String finalStatus, BiConsumer<ExecutionScope, Task> onCancelled) {
        ExecutionScope root = service().getById(rootScopeId);
        if (root == null) {
            return false;
        }
        List<ExecutionScope> all = new ArrayList<>(service().listByInstanceId(root.getInstanceId()));
        Map<Long, List<ExecutionScope>> children = new LinkedHashMap<>();
        for (ExecutionScope scope : all) {
            if (scope.getParentExecutionId() != null) {
                children.computeIfAbsent(scope.getParentExecutionId(), key -> new ArrayList<>()).add(scope);
            }
        }
        List<ExecutionScope> ordered = new ArrayList<>();
        collectPostOrder(root, children, ordered);
        boolean cancelled = false;
        for (ExecutionScope scope : ordered) {
            if (isTerminal(scope.getStatus())) {
                continue;
            }
            boolean claimed;
            if (FlowCons.EXEC_STATUS_ACTIVE.equals(scope.getStatus())) {
                claimed = claimInterrupt(scope.getId());
            } else if (FlowCons.EXEC_STATUS_COMPLETING.equals(scope.getStatus())) {
                claimed = true;
            } else if (FlowCons.EXEC_STATUS_RECONFIGURING.equals(scope.getStatus())) {
                claimed = claimFrom(scope.getId(), FlowCons.EXEC_STATUS_RECONFIGURING);
            } else {
                claimed = false;
            }
            if (!claimed) {
                continue;
            }
            Task ownerTask = scope.getOwnerTaskId() == null ? null
                : taskDao().selectById(scope.getOwnerTaskId());
            cancelCarriers(scope);
            if (finishScope(scope.getId(), finalStatus)) {
                cancelled = true;
                if (onCancelled != null) {
                    onCancelled.accept(scope, ownerTask);
                }
            }
        }
        return cancelled;
    }

    private void collectPostOrder(ExecutionScope scope, Map<Long, List<ExecutionScope>> children,
                                  List<ExecutionScope> ordered) {
        for (ExecutionScope child : children.getOrDefault(scope.getId(), List.of())) {
            collectPostOrder(child, children, ordered);
        }
        ordered.add(scope);
    }

    private boolean isTerminal(String status) {
        return FlowCons.EXEC_STATUS_COMPLETED.equals(status) || FlowCons.EXEC_STATUS_CANCELLED.equals(status)
            || FlowCons.EXEC_STATUS_ERROR.equals(status);
    }

    private void cancelCarriers(ExecutionScope scope) {
        Long instanceId = scope.getInstanceId();
        if (instanceId == null) {
            return;
        }
        Date now = new Date();
        eventWaitDao().cancelByExecutionId(instanceId, scope.getId(), now, null);
        List<Task> tasks = taskDao().selectByScope(instanceId, scope.getId(), null);
        if (CollUtil.isEmpty(tasks)) {
            return;
        }
        List<Long> taskIds = StreamUtils.toList(tasks, Task::getId);
        FlowEngine.eventWaitService().cancelByTaskIds(taskIds);
        FlowEngine.userService().deleteByTaskIds(taskIds);
        taskDao().deleteByIds(taskIds);
    }

    @SuppressWarnings("unchecked")
    private FlowTaskDao<Task> taskDao() {
        return (FlowTaskDao<Task>) FlowEngine.taskService().getDao();
    }

    @SuppressWarnings("unchecked")
    private FlowEventWaitDao<EventWait> eventWaitDao() {
        return (FlowEventWaitDao<EventWait>) FlowEngine.eventWaitService().getDao();
    }

    private ExecutionScopeService service() {
        return FlowEngine.executionScopeService();
    }
}
