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
package org.dromara.warm.flow.core.subprocess;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.capability.FlowCapability;
import org.dromara.warm.flow.core.capability.FlowCapabilityRegistry;
import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.constant.EventCons;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.entity.Definition;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.HisTask;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.ActivityStatus;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.FlowStatus;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.PublishStatus;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.service.impl.EventRuntimeHandler;
import org.dromara.warm.flow.core.spi.TenantHandler;
import org.dromara.warm.flow.core.spi.TenantScopeHolder;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.TestFlows;
import org.dromara.warm.flow.core.timer.EventTaskHandler;
import org.dromara.warm.flow.core.timer.EventWaitProcessor;
import org.dromara.warm.flow.core.timer.TimerWorkerId;
import org.dromara.warm.flow.core.workflow.context.WorkflowContext;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置子流程中优先级缺陷回归测试：后台租户上下文、错误逐层冒泡与内部并行终止清理。
 *
 * @author may
 */
class SubProcessMediumPriorityFixTest {

    private static final String OUTER_CONFIG = "{\"embeddedSubProcess\":{\"startNodeCode\":\"outer_start\","
        + "\"endNodeCode\":\"outer_end\"}}";
    private static final String INNER_CONFIG = "{\"embeddedSubProcess\":{\"startNodeCode\":\"sub_start\","
        + "\"endNodeCode\":\"sub_end\"}}";

    private static void enableSubProcess() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);
        FlowCapabilityRegistry.registerAll(FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1, FlowCapability.SUB_PROCESS_RUNTIME_V1);
    }

    @Test
    void eventWaitProcessorBindsTenantScopeForHandlerAndRestoresAfter() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            AtomicReference<String> observedHolder = new AtomicReference<>();
            AtomicReference<String> observedHandler = new AtomicReference<>();
            TenantHandler scopedHandler = new TenantHandler() {
                private final ThreadLocal<String> current = new ThreadLocal<>();

                @Override
                public String getTenantId() {
                    return current.get();
                }

                @Override
                public boolean supportsTenantScope() {
                    return true;
                }

                @Override
                public AutoCloseable withTenant(String tenantId) {
                    String previous = current.get();
                    current.set(tenantId);
                    AutoCloseable holder = TenantScopeHolder.open(tenantId);
                    return () -> {
                        holder.close();
                        if (previous == null) {
                            current.remove();
                        } else {
                            current.set(previous);
                        }
                    };
                }
            };
            harness.register(TenantHandler.class, scopedHandler);
            FlowEngine.initTenantHandler();
            harness.register(EventTaskHandler.class, new EventTaskHandler() {
                @Override
                public void handle(EventWait wait) {
                    handle(wait, null, () -> { });
                }

                @Override
                public void handle(EventWait wait, WorkflowContext context, Runnable completion) {
                    observedHolder.set(TenantScopeHolder.current());
                    observedHandler.set(scopedHandler.getTenantId());
                    completion.run();
                }
            });

            Date now = new Date();
            EventWait wait = FlowEngine.newEventWait().setId(9001L).setInstanceId(null)
                .setEventType(EventType.MESSAGE_CATCH.getValue()).setNodeCode("n1")
                .setWaitKind(EventCons.WAIT_KIND_EVENT).setStatus(EventCons.STATUS_WAITING)
                .setRetryCount(0).setRepeatCount(0).setVersion(0)
                .setNextTriggerAt(new Date(now.getTime() - 1000L))
                .setCreateTime(now).setUpdateTime(now).setTenantId("tenant-a");
            FlowEngine.eventWaitService().save(wait);
            assertTrue(harness.eventWaitDao.claimMessage(wait.getId(), 0, TimerWorkerId.get(),
                now, new Date(now.getTime() + 60_000L)));

            FlowEngine.eventWaitService().processClaimedMessage(wait, null);

            assertEquals("tenant-a", observedHolder.get());
            assertEquals("tenant-a", observedHandler.get());
            assertNull(TenantScopeHolder.current());
            assertNull(scopedHandler.getTenantId());
        }
    }

    @Test
    void subProcessWaitRefusesNonTransactionalFallbackWhenHandlerMissing() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            Date now = new Date();
            EventWait wait = FlowEngine.newEventWait().setId(9002L).setInstanceId(1L)
                .setExecutionId(100L).setEventType(EventType.MESSAGE_CATCH.getValue()).setNodeCode("n1")
                .setWaitKind(EventCons.WAIT_KIND_EVENT).setStatus(EventCons.STATUS_WAITING)
                .setRetryCount(0).setRepeatCount(0).setVersion(0)
                .setNextTriggerAt(new Date(now.getTime() - 1000L))
                .setCreateTime(now).setUpdateTime(now).setTenantId("tenant-a");
            FlowEngine.eventWaitService().save(wait);
            assertTrue(harness.eventWaitDao.claimMessage(wait.getId(), 0, TimerWorkerId.get(),
                now, new Date(now.getTime() + 60_000L)));

            new EventWaitProcessor(harness.eventWaitDao, FlowEngine.getFlowConfig())
                .process(wait, EventCons.STATUS_WAITING, wait.getNextTriggerAt(), null, null);

            EventWait after = FlowEngine.eventWaitService().getById(wait.getId());
            assertEquals(EventCons.STATUS_RETRY, after.getStatus());
            assertTrue(after.getLastError() != null && after.getLastError().contains("EventTaskHandler"));
        }
    }

    @Test
    void explicitScopeErrorBubblesToAncestorContainerBoundary() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            buildNestedBoundary("nested_error");
            Instance instance = FlowEngine.insService().start("biz-nested-error", "nested_error",
                TestFlows.context("zhangsan"));
            ExecutionScope outer = embedded(instance.getId(), "outer");
            ExecutionScope inner = embedded(instance.getId(), "inner_sub");

            FlowEngine.insService().throwError(instance.getId(), "E1", "boom", inner.getId());

            assertEquals(FlowCons.EXEC_STATUS_CANCELLED,
                FlowEngine.executionScopeService().getById(inner.getId()).getStatus());
            assertEquals(FlowCons.EXEC_STATUS_ERROR,
                FlowEngine.executionScopeService().getById(outer.getId()).getStatus());
            List<Task> tasks = TestFlows.pendingTasks(instance.getId());
            assertEquals(1, tasks.size());
            assertEquals("after_outer", tasks.get(0).getNodeCode());
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, root(instance.getId()).getStatus());
        }
    }

    @Test
    void uncaughtScopeErrorTerminatesRootInstance() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            buildSimpleEmbedded("uncaught_error");
            Instance instance = FlowEngine.insService().start("biz-uncaught-error", "uncaught_error",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = embedded(instance.getId(), "sub");

            FlowEngine.insService().throwError(instance.getId(), "E9", "boom", embedded.getId());

            Instance after = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.TERMINATE.getKey(), after.getFlowStatus());
            assertEquals(FlowCons.EXEC_STATUS_CANCELLED,
                FlowEngine.executionScopeService().getById(embedded.getId()).getStatus());
            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty());
        }
    }

    @Test
    void parallelInternalTerminateDoesNotLeaveZombieSiblingTask() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildParallelInternalTerminate("parallel_internal_terminate");
            Instance instance = FlowEngine.insService().start("biz-par-term", "parallel_internal_terminate",
                TestFlows.context("zhangsan"));
            Task first = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "first".equals(task.getNodeCode())).findFirst().orElseThrow();
            Task owner = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "sub".equals(task.getNodeCode())).findFirst().orElseThrow();

            FlowEngine.taskService().execute(first.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());

            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty(),
                "内部并行终止后不得残留同批创建的分支待办");
            List<HisTask> histories = FlowEngine.hisTaskService().getByInsId(instance.getId());
            assertTrue(histories.stream()
                .noneMatch(history -> "branch_a".equals(history.getNodeCode()) && owner.getId().equals(history.getTaskId())));
            HisTask firstHistory = histories.stream()
                .filter(history -> first.getId().equals(history.getTaskId())).findFirst().orElseThrow();
            assertEquals("term", firstHistory.getTargetNodeCode(),
                "被丢弃的同批分支节点不应继续作为历史目标节点");
        }
    }

    @Test
    void uncaughtScopeErrorWithoutPendingTasksStillTerminatesRoot() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            buildCatchOnlyEmbedded("uncaught_error_wait");
            Instance instance = FlowEngine.insService().start("biz-uncaught-wait", "uncaught_error_wait",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = embedded(instance.getId(), "sub");
            TestFlows.pendingTasks(instance.getId()).forEach(task -> harness.taskDao.removeRaw(task.getId()));
            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty());

            FlowEngine.insService().throwError(instance.getId(), "E9", "boom", embedded.getId());

            Instance after = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.TERMINATE.getKey(), after.getFlowStatus());
            assertEquals(FlowCons.EXEC_STATUS_CANCELLED,
                FlowEngine.executionScopeService().getById(embedded.getId()).getStatus());
        }
    }

    private static ExecutionScope root(Long instanceId) {
        return FlowEngine.executionScopeService().listByInstanceId(instanceId).stream()
            .filter(scope -> FlowCons.EXECUTION_TYPE_ROOT.equals(scope.getExecutionType()))
            .findFirst().orElseThrow();
    }

    private static ExecutionScope embedded(Long instanceId, String nodeCode) {
        return FlowEngine.executionScopeService().listByInstanceId(instanceId).stream()
            .filter(scope -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType())
                && nodeCode.equals(scope.getNodeCode()))
            .findFirst().orElseThrow();
    }

    private static Definition newPublished(String code) {
        Definition def = FlowEngine.newDef().setFlowCode(code).setFlowName(code).setVersion("1")
            .setIsPublish(PublishStatus.PUBLISHED.getKey())
            .setActivityStatus(ActivityStatus.ACTIVITY.getKey());
        FlowEngine.defService().save(def);
        return def;
    }

    private static void buildSimpleEmbedded(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, INNER_CONFIG);
        node(def, "end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "sub", "zhangsan");
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "start", "sub");
        skip(def, "sub", "end");
        skip(def, "sub_start", "inner");
        skip(def, "inner", "sub_end");
    }

    private static void buildCatchOnlyEmbedded(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, INNER_CONFIG);
        node(def, "end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        Node catchNode = node(def, "inner_catch", NodeType.BETWEEN.getKey(), "sub", null);
        catchNode.setEventType(EventType.MESSAGE_CATCH.getValue()).setEventName("go");
        FlowEngine.nodeService().updateById(catchNode);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "start", "sub");
        skip(def, "sub", "end");
        skip(def, "sub_start", "inner_catch");
        skip(def, "inner_catch", "sub_end");
    }

    private static void buildNestedBoundary(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "outer", NodeType.BETWEEN.getKey(), null, null, OUTER_CONFIG);
        Node boundary = node(def, "outerErr", NodeType.BETWEEN.getKey(), null, null);
        node(def, "after_outer", NodeType.BETWEEN.getKey(), null, "zhangsan");
        node(def, "end", NodeType.END.getKey(), null, null);
        boundary.setEventType(EventType.ERROR_BOUNDARY.getValue()).setEventName("E1")
            .setAttachedToNodeCode("outer").setInterrupting(true);
        FlowEngine.nodeService().updateById(boundary);
        node(def, "outer_start", NodeType.START.getKey(), "outer", null);
        node(def, "inner_sub", NodeType.BETWEEN.getKey(), "outer", null, INNER_CONFIG);
        node(def, "outer_end", NodeType.END.getKey(), "outer", null);
        node(def, "sub_start", NodeType.START.getKey(), "inner_sub", null);
        node(def, "inner_task", NodeType.BETWEEN.getKey(), "inner_sub", "zhangsan");
        node(def, "sub_end", NodeType.END.getKey(), "inner_sub", null);
        skip(def, "start", "outer");
        skip(def, "outer", "end");
        skip(def, "outerErr", "after_outer");
        skip(def, "after_outer", "end");
        skip(def, "outer_start", "inner_sub");
        skip(def, "inner_sub", "outer_end");
        skip(def, "sub_start", "inner_task");
        skip(def, "inner_task", "sub_end");
    }

    private static void buildParallelInternalTerminate(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, INNER_CONFIG);
        node(def, "end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "first", NodeType.BETWEEN.getKey(), "sub", "zhangsan");
        node(def, "fork", NodeType.PARALLEL.getKey(), "sub", null);
        node(def, "branch_a", NodeType.BETWEEN.getKey(), "sub", "zhangsan");
        Node terminate = node(def, "term", NodeType.BETWEEN.getKey(), "sub", null);
        terminate.setEventType(EventType.TERMINATE_END.getValue());
        FlowEngine.nodeService().updateById(terminate);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "start", "sub");
        skip(def, "sub", "end");
        skip(def, "sub_start", "first");
        skip(def, "first", "fork");
        skip(def, "fork", "branch_a");
        skip(def, "fork", "term");
        skip(def, "branch_a", "sub_end");
        skip(def, "term", "sub_end");
    }

    private static Node node(Definition def, String code, int type, String scope, String handler) {
        return node(def, code, type, scope, handler, null);
    }

    private static Node node(Definition def, String code, int type, String scope, String handler, String config) {
        Node node = FlowEngine.newNode().setDefinitionId(def.getId()).setNodeCode(code).setNodeName(code)
            .setNodeType(type).setNodeRatio("0").setPermissionFlag(handler).setNodeConfig(config)
            .setScopeNodeCode(scope);
        FlowEngine.nodeService().save(node);
        return node;
    }

    private static void skip(Definition def, String from, String to) {
        FlowEngine.skipService().save(FlowEngine.newSkip().setDefinitionId(def.getId())
            .setNowNodeCode(from).setNextNodeCode(to).setNowNodeType(1).setNextNodeType(1)
            .setSkipName(from + "_" + to).setSkipType(SkipType.PASS.getKey()));
    }
}
