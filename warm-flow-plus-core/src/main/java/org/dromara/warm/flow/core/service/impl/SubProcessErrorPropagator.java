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
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.utils.CollUtil;
import org.dromara.warm.flow.core.utils.StringUtils;
import org.dromara.warm.flow.core.workflow.context.WorkflowContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * 内置子流程内部错误传播器：从显式指定的执行作用域逐层向祖先容器边界查找
 * 匹配的 {@code ERROR_BOUNDARY} 守卫；全部未命中时终止根流程实例。
 *
 * @author may
 */
final class SubProcessErrorPropagator {

    private static final Logger log = LoggerFactory.getLogger(SubProcessErrorPropagator.class);

    private SubProcessErrorPropagator() {
    }

    /**
     * 从指定作用域向上冒泡错误；仅处理 {@code EMBEDDED} 作用域，ROOT / 未知作用域返回 {@code false}。
     *
     * @param instance    流程实例
     * @param executionId 抛出错误的作用域 ID
     * @param errorCode   错误码
     * @param errorMessage 错误描述
     * @return 已捕获或已终止根实例返回 {@code true}；非子流程作用域返回 {@code false}
     */
    static boolean propagate(Instance instance, Long executionId, String errorCode, String errorMessage) {
        if (instance == null || executionId == null || FlowEngine.executionScopeService() == null) {
            return false;
        }
        ExecutionScope scope = FlowEngine.executionScopeService().getById(executionId);
        if (scope == null || !FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType())) {
            return false;
        }
        while (scope != null && FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType())) {
            EventWait guard = findBoundaryGuard(instance.getId(), scope.getId(), errorCode);
            if (guard != null) {
                log.info("子流程错误已命中祖先容器边界 instanceId={} executionId={} boundaryNode={} errorCode={}",
                    instance.getId(), scope.getId(), guard.getNodeCode(), errorCode);
                return FlowEngine.eventWaitService().triggerErrorWait(guard, errorCode, errorMessage);
            }
            scope = scope.getParentExecutionId() == null ? null
                : FlowEngine.executionScopeService().getById(scope.getParentExecutionId());
        }
        terminateRoot(instance, errorCode, errorMessage);
        return true;
    }

    private static EventWait findBoundaryGuard(Long instanceId, Long executionId, String errorCode) {
        List<EventWait> waits = FlowEngine.eventWaitService().list(
            FlowEngine.newEventWait().setInstanceId(instanceId));
        EventWait exact = null;
        EventWait wildcard = null;
        for (EventWait wait : waits) {
            if (wait == null || !executionId.equals(wait.getExecutionId())) {
                continue;
            }
            boolean isEventKind = wait.getWaitKind() == null
                || EventCons.WAIT_KIND_EVENT.equals(wait.getWaitKind());
            boolean active = EventCons.STATUS_WAITING.equals(wait.getStatus())
                || EventCons.STATUS_RETRY.equals(wait.getStatus());
            if (!isEventKind || !active || !EventType.ERROR_BOUNDARY.getValue().equals(wait.getEventType())) {
                continue;
            }
            if (StringUtils.isNotEmpty(wait.getEventName()) && wait.getEventName().equals(errorCode)) {
                if (exact == null) {
                    exact = wait;
                }
            } else if (StringUtils.isEmpty(wait.getEventName()) && wildcard == null) {
                wildcard = wait;
            }
        }
        return exact != null ? exact : wildcard;
    }

    private static void terminateRoot(Instance instance, String errorCode, String errorMessage) {
        WorkflowContext context = WorkflowContext.create();
        context.setIgnore(true);
        context.setMessage(StringUtils.isEmpty(errorMessage)
            ? "子流程错误未被容器边界捕获，终止根实例: " + StringUtils.emptyDefault(errorCode, "")
            : errorMessage);
        log.warn("子流程错误未被任何容器边界捕获，终止根实例 instanceId={} errorCode={}",
            instance.getId(), errorCode);
        List<Task> pending = FlowEngine.taskService().getByInsId(instance.getId());
        if (CollUtil.isEmpty(pending)) {
            ((TaskServiceImpl) FlowEngine.taskService()).terminateWaitingInstance(instance.getId(), context);
            return;
        }
        FlowEngine.taskService().terminateByInstanceId(instance.getId(), context);
    }
}
