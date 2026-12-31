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
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.entity.Definition;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.HisTask;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.ActivityStatus;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.FlowStatus;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.PublishStatus;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.enums.TaskStatus;
import org.dromara.warm.flow.core.service.impl.EventRuntimeHandler;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.TestFlows;
import org.dromara.warm.flow.core.test.listener.RecordingServiceTaskHandler;
import org.dromara.warm.flow.core.timer.EventTaskHandler;
import org.dromara.warm.flow.core.workflow.context.WorkflowContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置子流程高优先级缺陷回归测试：事件/边界/恢复路径网关计数、终止权限与归档顺序、捕获等待作用域隔离。
 *
 * @author may
 */
class SubProcessHighPriorityFixTest {

    private static final String CONFIG = "{\"embeddedSubProcess\":{\"startNodeCode\":\"sub_start\","
        + "\"endNodeCode\":\"sub_end\"}}";

    private static void enableSubProcess() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);
        FlowCapabilityRegistry.registerAll(FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1, FlowCapability.SUB_PROCESS_RUNTIME_V1);
    }

    @Test
    void joinMovesInstanceSummaryToRemainingCatchWithoutCreatingTask() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            buildEventJoin("summary_catch");
            Instance instance = FlowEngine.insService().start("biz-summary-catch", "summary_catch",
                TestFlows.context("zhangsan"));
            Task task = TestFlows.pendingTasks(instance.getId()).get(0);
            FlowEngine.taskService().execute(task.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty());
            assertEquals("mc", FlowEngine.insService().getById(instance.getId()).getNodeCode());
        }
    }

    @Test
    void eventExitThroughParallelJoinWaitsForOtherBranch() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            buildEventJoin("event_join");
            Instance instance = FlowEngine.insService().start("biz-ev-join", "event_join",
                TestFlows.context("zhangsan"));
            ExecutionScope root = root(instance.getId());
            assertEquals(2, root.getActiveCount());
            assertTrue(TestFlows.pendingTasks(instance.getId()).stream()
                .anyMatch(task -> "n1".equals(task.getNodeCode())));
            assertEquals(1, FlowEngine.eventWaitService().getActiveByInstanceId(instance.getId()).size());

            FlowEngine.insService().triggerMessage(instance.getId(), "go", null,
                TestFlows.context("zhangsan"));

            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, root(instance.getId()).getStatus());
            assertEquals(1, root(instance.getId()).getActiveCount(),
                "事件分支被汇聚点吸收后应减 1，并等待人工分支");
            assertTrue(TestFlows.pendingTasks(instance.getId()).stream()
                .noneMatch(task -> "after".equals(task.getNodeCode())),
                "另一并行分支未完成前不得穿过汇聚网关");

            Task n1 = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "n1".equals(task.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(n1.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            Task after = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "after".equals(task.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(after.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());

            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, root(instance.getId()).getStatus());
        }
    }

    @Test
    void eventExitToParallelSplitIncrementsActiveCountAndCompletes() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            buildEventSplit("event_split");
            Instance instance = FlowEngine.insService().start("biz-ev-split", "event_split",
                TestFlows.context("zhangsan"));
            assertEquals(1, root(instance.getId()).getActiveCount());

            FlowEngine.insService().triggerMessage(instance.getId(), "go", null,
                TestFlows.context("zhangsan"));

            assertEquals(2, root(instance.getId()).getActiveCount(),
                "事件出口拆分出的两条并行路径必须计入 active_count");
            Set<String> pendingNodes = TestFlows.pendingTasks(instance.getId()).stream()
                .map(Task::getNodeCode).collect(Collectors.toSet());
            assertEquals(Set.of("a", "b"), pendingNodes);

            Task a = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "a".equals(task.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(a.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            assertEquals(1, root(instance.getId()).getActiveCount(), "被汇聚点吸收的分支应减 1");

            Task b = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "b".equals(task.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(b.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());

            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, root(instance.getId()).getStatus());
        }
    }

    @Test
    void ordinaryInstanceTerminateKeepsTaskPermissionWithSubProcessSupport() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            Definition def = newPublished("ordinary_terminate");
            node(def, "start", NodeType.START.getKey(), null, null);
            node(def, "apply", NodeType.BETWEEN.getKey(), null, "lisi");
            node(def, "end", NodeType.END.getKey(), null, null);
            skip(def, "start", "apply");
            skip(def, "apply", "end");

            WorkflowContext starter = new WorkflowContext();
            starter.setHandler("zhangsan");
            Instance instance = FlowEngine.insService().start("biz-ord-terminate", "ordinary_terminate", starter);
            WorkflowContext approver = new WorkflowContext();
            approver.setHandler("lisi");
            approver.setPermissions(List.of("lisi"));

            FlowEngine.taskService().terminateByInstanceId(instance.getId(), approver);

            Instance terminated = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.TERMINATE.getKey(), terminated.getFlowStatus());
            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty());
        }
    }

    @Test
    void terminateArchivesOtherPendingTasksBeforeCancellingScopes() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            Instance instance = TestFlows.startParallelFlow("terminate_archive", "biz-terminate-archive");
            Task acting = TestFlows.pendingTasks(instance.getId()).get(0);
            Task rest = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> !Objects.equals(task.getId(), acting.getId())).findFirst().orElseThrow();

            FlowEngine.taskService().terminateByInstanceId(instance.getId(),
                TestFlows.context(TestFlows.HANDLER));

            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty());
            List<HisTask> histories = FlowEngine.hisTaskService().getByInsId(instance.getId());
            assertTrue(histories.stream().anyMatch(history -> Objects.equals(history.getTaskId(), rest.getId())
                    && TaskStatus.INVALID.getKey().equals(history.getFlowStatus())),
                "作用域取消前应先按失效归档其它未办任务: " + histories);
        }
    }

    @Test
    void catchWaitDeduplicationIsIsolatedByExecutionId() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildConcurrentContainerEntry("concurrent_catch");
            Instance instance = FlowEngine.insService().start("biz-concurrent-catch", "concurrent_catch",
                TestFlows.context("zhangsan"));
            Task pa = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "pa".equals(task.getNodeCode())).findFirst().orElseThrow();
            Task pb = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "pb".equals(task.getNodeCode())).findFirst().orElseThrow();

            FlowEngine.taskService().execute(pa.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            FlowEngine.taskService().execute(pb.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());

            List<ExecutionScope> scopes = FlowEngine.executionScopeService().listByInstanceId(instance.getId());
            List<ExecutionScope> embedded = scopes.stream()
                .filter(scope -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType())).toList();
            assertEquals(2, embedded.size());
            List<EventWait> waits = FlowEngine.eventWaitService().getActiveByInstanceId(instance.getId());
            List<EventWait> catches = waits.stream()
                .filter(wait -> "inner_catch".equals(wait.getNodeCode())).toList();
            assertEquals(2, catches.size(), "同一容器并发进入的两次调用必须各自创建捕获等待");
            assertEquals(2, catches.stream().map(EventWait::getExecutionId).distinct().count());
            assertTrue(embedded.stream().allMatch(scope -> FlowCons.EXEC_STATUS_ACTIVE.equals(scope.getStatus())));
        }
    }

    @Test
    void subProcessResumeChainsAutoPassAndServiceTask() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildAutoPassAfterSub("auto_pass_after_sub");
            Instance instance = FlowEngine.insService().start("biz-auto-pass-sub", "auto_pass_after_sub",
                TestFlows.context("zhangsan"));
            Task inner = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "inner".equals(task.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(inner.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty());
        }
    }

    @Test
    void subProcessResumeAdvancesServiceTask() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildServiceAfterSub("service_after_sub");
            Instance instance = FlowEngine.insService().start("biz-service-after-sub", "service_after_sub",
                TestFlows.context("zhangsan"));
            Task inner = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "inner".equals(task.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(inner.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertTrue(TestFlows.pendingTasks(instance.getId()).isEmpty());
            assertNotNull(RecordingServiceTaskHandler.LAST_VARIABLES);
            assertEquals("ran", RecordingServiceTaskHandler.LAST_VARIABLES.get("svcFlag"));
        }
    }

    private static ExecutionScope root(Long instanceId) {
        return FlowEngine.executionScopeService().listByInstanceId(instanceId).stream()
            .filter(scope -> FlowCons.EXECUTION_TYPE_ROOT.equals(scope.getExecutionType()))
            .findFirst().orElseThrow();
    }

    private static Definition newPublished(String code) {
        Definition def = FlowEngine.newDef().setFlowCode(code).setFlowName(code).setVersion("1")
            .setIsPublish(PublishStatus.PUBLISHED.getKey())
            .setActivityStatus(ActivityStatus.ACTIVITY.getKey());
        FlowEngine.defService().save(def);
        return def;
    }

    private static void buildEventJoin(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "split", NodeType.PARALLEL.getKey(), null, null);
        Node mc = node(def, "mc", NodeType.BETWEEN.getKey(), null, null);
        node(def, "n1", NodeType.BETWEEN.getKey(), null, "zhangsan");
        node(def, "join", NodeType.PARALLEL.getKey(), null, null);
        node(def, "after", NodeType.BETWEEN.getKey(), null, "zhangsan");
        node(def, "end", NodeType.END.getKey(), null, null);
        mc.setEventType(EventType.MESSAGE_CATCH.getValue()).setEventName("go");
        FlowEngine.nodeService().updateById(mc);
        skip(def, "start", "split");
        skip(def, "split", "mc");
        skip(def, "split", "n1");
        skip(def, "mc", "join");
        skip(def, "n1", "join");
        skip(def, "join", "after");
        skip(def, "after", "end");
    }

    private static void buildEventSplit(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, null);
        Node mc = node(def, "mc", NodeType.BETWEEN.getKey(), null, null);
        node(def, "split", NodeType.PARALLEL.getKey(), null, null);
        node(def, "a", NodeType.BETWEEN.getKey(), null, "zhangsan");
        node(def, "b", NodeType.BETWEEN.getKey(), null, "zhangsan");
        node(def, "join", NodeType.PARALLEL.getKey(), null, null);
        node(def, "end", NodeType.END.getKey(), null, null);
        mc.setEventType(EventType.MESSAGE_CATCH.getValue()).setEventName("go");
        FlowEngine.nodeService().updateById(mc);
        skip(def, "start", "mc");
        skip(def, "mc", "split");
        skip(def, "split", "a");
        skip(def, "split", "b");
        skip(def, "a", "join");
        skip(def, "b", "join");
        skip(def, "join", "end");
    }

    private static void buildConcurrentContainerEntry(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "fork", NodeType.PARALLEL.getKey(), null, null);
        node(def, "pa", NodeType.BETWEEN.getKey(), null, "zhangsan");
        node(def, "pb", NodeType.BETWEEN.getKey(), null, "zhangsan");
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, CONFIG);
        node(def, "end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        Node catchNode = node(def, "inner_catch", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        catchNode.setEventType(EventType.MESSAGE_CATCH.getValue()).setEventName("go");
        FlowEngine.nodeService().updateById(catchNode);
        skip(def, "start", "fork");
        skip(def, "fork", "pa");
        skip(def, "fork", "pb");
        skip(def, "pa", "sub");
        skip(def, "pb", "sub");
        skip(def, "sub", "end");
        skip(def, "sub_start", "inner_catch");
        skip(def, "inner_catch", "sub_end");
    }

    private static void buildAutoPassAfterSub(String code) {
        Definition def = FlowEngine.newDef().setFlowCode(code).setFlowName(code).setVersion("1")
            .setIsPublish(PublishStatus.PUBLISHED.getKey())
            .setActivityStatus(ActivityStatus.ACTIVITY.getKey())
            .setDefConfig("{\"autoPass\":true}");
        FlowEngine.defService().save(def);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, CONFIG);
        node(def, "after", NodeType.BETWEEN.getKey(), null, "zhangsan");
        node(def, "end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "sub", "zhangsan");
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "start", "sub");
        skip(def, "sub", "after");
        skip(def, "after", "end");
        skip(def, "sub_start", "inner");
        skip(def, "inner", "sub_end");
    }

    private static void buildServiceAfterSub(String code) {
        Definition def = newPublished(code);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, CONFIG);
        node(def, "svc", NodeType.SERVICE.getKey(), null, null,
            "{\"serviceTask\":{\"type\":\"class\",\"handler\":\""
                + RecordingServiceTaskHandler.class.getName() + "\"}}");
        node(def, "end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "sub", "zhangsan");
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "start", "sub");
        skip(def, "sub", "svc");
        skip(def, "svc", "end");
        skip(def, "sub_start", "inner");
        skip(def, "inner", "sub_end");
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
