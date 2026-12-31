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
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.ActivityStatus;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.FlowStatus;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.PublishStatus;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.invoker.FrameInvoker;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.service.impl.EventRuntimeHandler;
import org.dromara.warm.flow.core.service.impl.InstanceRestartCoordinator;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.TestFlows;
import org.dromara.warm.flow.core.timer.EventTaskHandler;
import org.dromara.warm.flow.core.workflow.WorkflowService;
import org.dromara.warm.flow.core.workflow.context.WorkflowContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置子流程与撤回、跨作用域跳转、重启、删除、定向事件触发的正交回归测试。
 *
 * @author may
 */
class EmbeddedOrthogonalFeaturesTest {

    private static final String CONFIG = "{\"embeddedSubProcess\":{\"startNodeCode\":\"sub_start\","
        + "\"endNodeCode\":\"sub_end\"}}";

    private static void enableSubProcess() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);
        FlowCapabilityRegistry.registerAll(FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1, FlowCapability.SUB_PROCESS_RUNTIME_V1);
    }

    @Test
    void revokeReconfiguresRootAndCancelsEmbeddedSubtree() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildSingle("revoke_flow");
            Instance instance = FlowEngine.insService().start("biz-revoke", "revoke_flow",
                TestFlows.context("zhangsan"));
            ExecutionScope root = root(instance.getId(), FlowCons.EXEC_STATUS_ACTIVE);
            ExecutionScope oldEmbedded = harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType()))
                .findFirst().orElseThrow();

            FlowEngine.taskService().revoke(instance.getId(), TestFlows.context("zhangsan"));

            ExecutionScope rootAfter = FlowEngine.executionScopeService().getById(root.getId());
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, rootAfter.getStatus());
            assertEquals(1, rootAfter.getActiveCount());
            ExecutionScope oldAfter = FlowEngine.executionScopeService().getById(oldEmbedded.getId());
            assertEquals(FlowCons.EXEC_STATUS_CANCELLED, oldAfter.getStatus());
            List<ExecutionScope> scopes = FlowEngine.executionScopeService().listByInstanceId(instance.getId());
            long activeEmbedded = scopes.stream().filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType())
                && FlowCons.EXEC_STATUS_ACTIVE.equals(s.getStatus())).count();
            assertEquals(1, activeEmbedded);
        }
    }

    @Test
    void crossScopeJumpIsRejectedExplicitly() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildSingle("jump_flow");
            Instance instance = FlowEngine.insService().start("biz-jump", "jump_flow",
                TestFlows.context("zhangsan"));
            Task inner = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "inner".equals(t.getNodeCode())).findFirst().orElseThrow();
            WorkflowContext context = TestFlows.context("zhangsan");
            context.setTargetNodeCode("sub");
            FlowException error = assertThrows(FlowException.class,
                () -> FlowEngine.taskService().execute(inner.getId(), context, SkipType.PASS.getKey()));
            assertTrue(error.getMessage().contains("不支持跨子流程作用域退回或跳转"));
        }
    }

    @Test
    void restartRejectsInternalTargetAndCreatesNewRootExecutionForRootTarget() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildSingle("restart_embedded");
            Instance embeddedInstance = FlowEngine.insService().start("biz-r1", "restart_embedded",
                TestFlows.context("zhangsan"));
            Task inner = FlowEngine.taskService().getByInsId(embeddedInstance.getId()).stream()
                .filter(t -> "inner".equals(t.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(inner.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            FlowException internal = assertThrows(FlowException.class,
                () -> InstanceRestartCoordinator.restart(embeddedInstance.getId(), "inner",
                    List.of("zhangsan"), TestFlows.context("zhangsan")));
            assertTrue(internal.getMessage().contains("重启目标不支持子流程节点或子流程内部节点"));
            FlowException holder = assertThrows(FlowException.class,
                () -> InstanceRestartCoordinator.restart(embeddedInstance.getId(), "sub",
                    List.of("zhangsan"), TestFlows.context("zhangsan")));
            assertTrue(holder.getMessage().contains("重启目标不支持子流程节点或子流程内部节点"));

            buildSimple("restart_simple");
            Instance instance = FlowEngine.insService().start("biz-r2", "restart_simple",
                TestFlows.context("zhangsan"));
            Task apply = FlowEngine.taskService().getByInsId(instance.getId()).get(0);
            FlowEngine.taskService().execute(apply.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            ExecutionScope oldRoot = root(instance.getId(), FlowCons.EXEC_STATUS_COMPLETED);
            Instance restarted = InstanceRestartCoordinator.restart(instance.getId(), "apply",
                List.of("zhangsan"), TestFlows.context("zhangsan"));
            assertEquals(FlowStatus.WAITING.getKey(), restarted.getFlowStatus());
            List<ExecutionScope> scopes = FlowEngine.executionScopeService().listByInstanceId(instance.getId());
            List<ExecutionScope> roots = scopes.stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_ROOT.equals(s.getExecutionType())).toList();
            assertEquals(2, roots.size());
            ExecutionScope newRoot = roots.stream().filter(s -> !s.getId().equals(oldRoot.getId()))
                .findFirst().orElseThrow();
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, newRoot.getStatus());
            assertEquals(1, newRoot.getActiveCount());
            Task newTask = FlowEngine.taskService().getByInsId(instance.getId()).get(0);
            assertEquals(newRoot.getId(), newTask.getExecutionId());
        }
    }

    @Test
    void ordinaryActiveInstanceWithOnlyRootCanStillBeRemoved() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildSimple("ordinary_remove");
            Instance instance = FlowEngine.insService().start("biz-ordinary", "ordinary_remove",
                TestFlows.context("zhangsan"));
            Long id = instance.getId();
            assertNotNull(root(id, FlowCons.EXEC_STATUS_ACTIVE));
            assertTrue(FlowEngine.insService().remove(List.of(id)));
            assertTrue(harness.executionScopeDao.selectByInstanceId(id).isEmpty());
            assertTrue(TestFlows.pendingTasks(id).isEmpty());
            assertEquals(0, harness.insDao.size());
        }
    }

    @Test
    void activeEmbeddedInstanceCanBeRemovedDirectly() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildSingle("remove_flow");
            Instance instance = FlowEngine.insService().start("biz-remove", "remove_flow",
                TestFlows.context("zhangsan"));
            buildSimple("keep_ordinary");
            Instance ordinary = FlowEngine.insService().start("biz-keep", "keep_ordinary", TestFlows.context("zhangsan"));
            assertNotNull(root(instance.getId(), FlowCons.EXEC_STATUS_ACTIVE));
            assertEquals(1, harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(scope -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType())).count());
            assertTrue(harness.taskDao.size() > 0, "前置：活跃子流程应有待办");
            assertTrue(harness.hisTaskDao.size() > 0, "前置：应有历史任务");
            assertTrue(harness.userDao.size() > 0, "前置：应有办理人记录");

            assertTrue(FlowEngine.insService().remove(List.of(ordinary.getId(), instance.getId())));
            // 关联表全部清空：实例、执行作用域、待办、历史任务、办理人、等待事件
            assertEquals(0, harness.insDao.size());
            assertEquals(0, harness.executionScopeDao.size());
            assertEquals(0, harness.taskDao.size());
            assertEquals(0, harness.hisTaskDao.size());
            assertEquals(0, harness.userDao.size());
            assertEquals(0, harness.eventWaitDao.size());
            assertTrue(harness.executionScopeDao.selectByInstanceId(instance.getId()).isEmpty());
            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty());
            assertTrue(TestFlows.pendingTasks(ordinary.getId()).isEmpty());
        }
    }

    @Test
    void activeEmbeddedWithEventWaitsLeavesNoOrphanDataAfterRemove() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            buildParallelCatch("remove_wait_flow");
            Instance instance = FlowEngine.insService().start("biz-remove-wait", "remove_wait_flow",
                TestFlows.context("zhangsan"));
            assertTrue(harness.eventWaitDao.size() >= 2, "前置：应存在等待中的事件记录");
            assertTrue(harness.executionScopeDao.size() >= 3, "前置：应存在 ROOT + 两个 EMBEDDED 作用域");

            assertTrue(FlowEngine.insService().remove(List.of(instance.getId())));
            assertEquals(0, harness.insDao.size());
            assertEquals(0, harness.executionScopeDao.size());
            assertEquals(0, harness.taskDao.size());
            assertEquals(0, harness.hisTaskDao.size());
            assertEquals(0, harness.userDao.size());
            assertEquals(0, harness.eventWaitDao.size());
        }
    }

    @Test
    void duplicateMessageCatchAcrossExecutionsRequiresTargetedTrigger() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            buildParallelCatch("parallel_catch");
            Instance instance = FlowEngine.insService().start("biz-msg", "parallel_catch",
                TestFlows.context("zhangsan"));
            List<EventWait> waits = FlowEngine.eventWaitService().list(FlowEngine.newEventWait()
                .setInstanceId(instance.getId()));
            List<EventWait> active = waits.stream().filter(w -> EventCons.STATUS_WAITING.equals(w.getStatus())).toList();
            assertEquals(2, active.size());
            Long c1Id = active.stream().filter(w -> "c1_catch".equals(w.getNodeCode()))
                .map(EventWait::getExecutionId).findFirst().orElseThrow();
            Long c2Id = active.stream().filter(w -> "c2_catch".equals(w.getNodeCode()))
                .map(EventWait::getExecutionId).findFirst().orElseThrow();
            assertNotNull(c1Id);
            assertNotNull(c2Id);
            assertTrue(!c1Id.equals(c2Id));

            FlowException ambiguous = assertThrows(FlowException.class,
                () -> FlowEngine.insService().triggerMessage(instance.getId(), "go", null,
                    TestFlows.context("zhangsan")));
            assertTrue(ambiguous.getMessage().contains("请指定 executionId 触发"));

            WorkflowService workflow = FrameInvoker.getBean(WorkflowService.class);
            if (workflow == null) {
                workflow = new org.dromara.warm.flow.core.workflow.WorkflowServiceImpl();
            }
            workflow.triggerMessage(instance.getId(), "go", null, c1Id, TestFlows.context("zhangsan"));
            EventWait c1Wait = FlowEngine.eventWaitService().getById(active.stream()
                .filter(w -> "c1_catch".equals(w.getNodeCode())).findFirst().orElseThrow().getId());
            EventWait c2Wait = FlowEngine.eventWaitService().getById(active.stream()
                .filter(w -> "c2_catch".equals(w.getNodeCode())).findFirst().orElseThrow().getId());
            assertTrue(c1Wait == null || !EventCons.STATUS_WAITING.equals(c1Wait.getStatus()));
            assertEquals(EventCons.STATUS_WAITING, c2Wait.getStatus());
            ExecutionScope c2After = FlowEngine.executionScopeService().getById(c2Id);
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, c2After.getStatus());
        }
    }

    private static ExecutionScope root(Long instanceId, String status) {
        return FlowEngine.executionScopeService().listByInstanceId(instanceId).stream()
            .filter(s -> FlowCons.EXECUTION_TYPE_ROOT.equals(s.getExecutionType()) && status.equals(s.getStatus()))
            .findFirst().orElseThrow();
    }

    private static Definition newPublished(String code) {
        Definition def = FlowEngine.newDef().setFlowCode(code).setFlowName(code).setVersion("1")
            .setIsPublish(PublishStatus.PUBLISHED.getKey()).setActivityStatus(ActivityStatus.ACTIVITY.getKey());
        FlowEngine.defService().save(def);
        return def;
    }

    private static void buildSingle(String code) {
        Definition def = newPublished(code);
        node(def, "root_start", NodeType.START.getKey(), null, "zhangsan", null);
        node(def, "root_gateway", NodeType.SERIAL.getKey(), null, null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, CONFIG);
        node(def, "root_end", NodeType.END.getKey(), null, null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null, null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "sub", "zhangsan", null);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null, null);
        skip(def, "root_start", "root_gateway");
        skip(def, "root_gateway", "sub");
        skip(def, "sub", "root_end");
        skip(def, "sub_start", "inner");
        skip(def, "inner", "sub_end");
    }

    private static void buildSimple(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, "zhangsan", null);
        node(def, "apply", NodeType.BETWEEN.getKey(), null, "zhangsan", null);
        node(def, "end", NodeType.END.getKey(), null, null, null);
        skip(def, "start", "apply");
        skip(def, "apply", "end");
    }

    private static void buildParallelCatch(String code) {
        Definition def = newPublished(code);
        node(def, "root_start", NodeType.START.getKey(), null, "zhangsan", null);
        node(def, "split", NodeType.PARALLEL.getKey(), null, null, null);
        node(def, "c1", NodeType.BETWEEN.getKey(), null, null,
            "{\"embeddedSubProcess\":{\"startNodeCode\":\"c1_start\",\"endNodeCode\":\"c1_end\"}}");
        node(def, "c2", NodeType.BETWEEN.getKey(), null, null,
            "{\"embeddedSubProcess\":{\"startNodeCode\":\"c2_start\",\"endNodeCode\":\"c2_end\"}}");
        node(def, "after1", NodeType.BETWEEN.getKey(), null, "zhangsan", null);
        node(def, "after2", NodeType.BETWEEN.getKey(), null, "zhangsan", null);
        node(def, "c1_start", NodeType.START.getKey(), "c1", null, null);
        node(def, "c1_catch", NodeType.BETWEEN.getKey(), "c1", null, null);
        node(def, "c1_end", NodeType.END.getKey(), "c1", null, null);
        node(def, "c2_start", NodeType.START.getKey(), "c2", null, null);
        node(def, "c2_catch", NodeType.BETWEEN.getKey(), "c2", null, null);
        node(def, "c2_end", NodeType.END.getKey(), "c2", null, null);
        Node c1Catch = FlowEngine.nodeService().getByDefIdAndNodeCode(def.getId(), "c1_catch");
        c1Catch.setEventType(EventType.MESSAGE_CATCH.getValue()).setEventName("go");
        FlowEngine.nodeService().updateById(c1Catch);
        Node c2Catch = FlowEngine.nodeService().getByDefIdAndNodeCode(def.getId(), "c2_catch");
        c2Catch.setEventType(EventType.MESSAGE_CATCH.getValue()).setEventName("go");
        FlowEngine.nodeService().updateById(c2Catch);
        skip(def, "root_start", "split");
        skip(def, "split", "c1");
        skip(def, "split", "c2");
        skip(def, "c1", "after1");
        skip(def, "c2", "after2");
        skip(def, "c1_start", "c1_catch");
        skip(def, "c1_catch", "c1_end");
        skip(def, "c2_start", "c2_catch");
        skip(def, "c2_catch", "c2_end");
    }

    private static void node(Definition def, String code, int type, String scope, String handler, String config) {
        Node node = FlowEngine.newNode().setDefinitionId(def.getId()).setNodeCode(code).setNodeName(code)
            .setNodeType(type).setNodeRatio("0").setPermissionFlag(handler).setNodeConfig(config)
            .setScopeNodeCode(scope);
        FlowEngine.nodeService().save(node);
    }

    private static void skip(Definition def, String from, String to) {
        FlowEngine.skipService().save(FlowEngine.newSkip().setDefinitionId(def.getId())
            .setNowNodeCode(from).setNextNodeCode(to).setNowNodeType(1).setNextNodeType(1)
            .setSkipName(from + "_" + to).setSkipType(SkipType.PASS.getKey()));
    }
}
