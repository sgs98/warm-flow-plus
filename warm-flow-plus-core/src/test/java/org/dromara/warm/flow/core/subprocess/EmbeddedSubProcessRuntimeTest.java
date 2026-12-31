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
import org.dromara.warm.flow.core.dto.DefJson;
import org.dromara.warm.flow.core.entity.Definition;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.ActivityStatus;
import org.dromara.warm.flow.core.enums.ChartStatus;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.FlowStatus;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.PublishStatus;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.TestFlows;
import org.dromara.warm.flow.core.workflow.context.WorkflowContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置子流程单层 / 嵌套 / 内部终止结束运行时特征测试。
 *
 * @author may
 */
class EmbeddedSubProcessRuntimeTest {

    private static final String CONFIG = "{\"embeddedSubProcess\":{\"startNodeCode\":\"sub_start\","
        + "\"endNodeCode\":\"sub_end\"}}";

    private static void enableSubProcess() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);
        FlowCapabilityRegistry.registerAll(FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1, FlowCapability.SUB_PROCESS_RUNTIME_V1);
    }

    @Test
    void publishedSubProcessRequiresTransactionSupportBeforeStart() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildSingleLayer("missing_tx");
            FlowCapabilityRegistry.unregister(FlowCapability.FLOW_MUTATION_TX_V1);
            FlowException error = assertThrows(FlowException.class, () -> FlowEngine.insService()
                .start("biz-no-tx", "missing_tx", TestFlows.context("zhangsan")));
            assertTrue(error.getMessage().contains("FLOW_MUTATION_TX_V1"));
            assertEquals(0, harness.insDao.size());
            assertEquals(0, harness.taskDao.size());
        }
    }

    @Test
    void singleLayerEnterCompleteAndResumeParent() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            Definition def = buildSingleLayer("embedded_single");
            Instance instance = FlowEngine.insService().start("biz-single", "embedded_single",
                TestFlows.context("zhangsan"));
            ExecutionScope root = onlyRoot(instance.getId());
            ExecutionScope embedded = harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType()))
                .findFirst().orElseThrow();
            assertEquals(root.getId(), embedded.getParentExecutionId());
            assertEquals("sub", embedded.getNodeCode());
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, embedded.getStatus());
            assertEquals(1, embedded.getActiveCount());

            List<Task> pending = FlowEngine.taskService().getByInsId(instance.getId());
            Task owner = pending.stream().filter(t -> "sub".equals(t.getNodeCode())).findFirst().orElseThrow();
            Task inner = pending.stream().filter(t -> "inner".equals(t.getNodeCode())).findFirst().orElseThrow();
            assertEquals(root.getId(), owner.getExecutionId());
            assertEquals(embedded.getId(), inner.getExecutionId());
            assertEquals(embedded.getId(), inner.getExecutionId());
            assertTrue(owner.getPermissionList() == null || owner.getPermissionList().isEmpty());

            FlowEngine.taskService().execute(inner.getId(), TestFlows.context("zhangsan"),
                SkipType.PASS.getKey());

            ExecutionScope completedEmbedded = FlowEngine.executionScopeService().getById(embedded.getId());
            ExecutionScope completedRoot = FlowEngine.executionScopeService().getById(root.getId());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, completedEmbedded.getStatus());
            assertEquals(0, completedEmbedded.getActiveCount());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, completedRoot.getStatus());
            assertEquals(0, completedRoot.getActiveCount());
            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertEquals("root_end", finished.getNodeCode());
            assertTrue(FlowEngine.taskService().getByInsId(instance.getId()).isEmpty());
            assertEquals(0, FlowEngine.eventWaitService().getActiveByInstanceId(instance.getId()).size());
        }
    }

    @Test
    void nestedEmbeddedCompletesInnerThenOuter() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildNested("embedded_nested");
            Instance instance = FlowEngine.insService().start("biz-nested", "embedded_nested",
                TestFlows.context("zhangsan"));
            List<ExecutionScope> scopes = harness.executionScopeDao.selectByInstanceId(instance.getId());
            assertEquals(3, scopes.size());
            ExecutionScope root = scopes.stream().filter(s -> FlowCons.EXECUTION_TYPE_ROOT.equals(s.getExecutionType()))
                .findFirst().orElseThrow();
            ExecutionScope outer = scopes.stream().filter(s -> "outer".equals(s.getNodeCode())).findFirst().orElseThrow();
            ExecutionScope inner = scopes.stream().filter(s -> "inner_sub".equals(s.getNodeCode())).findFirst().orElseThrow();
            assertEquals(root.getId(), outer.getParentExecutionId());
            assertEquals(outer.getId(), inner.getParentExecutionId());

            Task innerTask = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "inner_task".equals(t.getNodeCode())).findFirst().orElseThrow();
            assertEquals(inner.getId(), innerTask.getExecutionId());
            FlowEngine.taskService().execute(innerTask.getId(), TestFlows.context("zhangsan"),
                SkipType.PASS.getKey());

            ExecutionScope innerAfter = FlowEngine.executionScopeService().getById(inner.getId());
            ExecutionScope outerAfter = FlowEngine.executionScopeService().getById(outer.getId());
            ExecutionScope rootAfter = FlowEngine.executionScopeService().getById(root.getId());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, innerAfter.getStatus());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, outerAfter.getStatus());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, rootAfter.getStatus());
            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertTrue(FlowEngine.taskService().getByInsId(instance.getId()).isEmpty());
        }
    }

    @Test
    void internalTerminateEndCompletesOnlyEmbeddedScope() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildTerminate("embedded_terminate");
            Instance instance = FlowEngine.insService().start("biz-term", "embedded_terminate",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType()))
                .findFirst().orElseThrow();
            Task term = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "inner_task".equals(t.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(term.getId(), TestFlows.context("zhangsan"),
                SkipType.PASS.getKey());
            ExecutionScope embeddedAfter = FlowEngine.executionScopeService().getById(embedded.getId());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, embeddedAfter.getStatus());
            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertEquals("root_end", finished.getNodeCode());
        }
    }

    @Test
    void joinMovesInstanceSummaryToRemainingApprovalNotContainer() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            enableSubProcess();
            buildInternalParallel("summary_join");
            Instance instance = FlowEngine.insService().start("biz-summary", "summary_join",
                TestFlows.context("zhangsan"));
            List<Task> tasks = FlowEngine.taskService().getByInsId(instance.getId());
            Task current = tasks.stream().filter(t -> t.getNodeCode().equals(instance.getNodeCode()))
                .findFirst().orElseThrow();
            Task remaining = tasks.stream().filter(t -> t.getNodeCode().startsWith("branch_")
                && !t.getId().equals(current.getId())).findFirst().orElseThrow();
            String status = instance.getFlowStatus();
            FlowEngine.taskService().execute(current.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            Instance saved = FlowEngine.insService().getById(instance.getId());
            assertEquals(remaining.getNodeCode(), saved.getNodeCode());
            assertEquals(remaining.getNodeName(), saved.getNodeName());
            assertEquals(remaining.getNodeType(), saved.getNodeType());
            assertEquals(status, saved.getFlowStatus());
        }
    }

    @Test
    void embeddedExitWaitingAtParentJoinPointsToOuterSibling() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            enableSubProcess();
            Definition def = newPublished("summary_parent");
            node(def, "start", NodeType.START.getKey(), null, null);
            node(def, "fork", NodeType.PARALLEL.getKey(), null, null);
            node(def, "other", NodeType.BETWEEN.getKey(), null, null);
            node(def, "sub", NodeType.BETWEEN.getKey(), null, CONFIG);
            node(def, "sub_start", NodeType.START.getKey(), "sub", null);
            node(def, "inner", NodeType.BETWEEN.getKey(), "sub", null);
            node(def, "sub_end", NodeType.END.getKey(), "sub", null);
            node(def, "join", NodeType.PARALLEL.getKey(), null, null);
            node(def, "end", NodeType.END.getKey(), null, null);
            skip(def, "start", "fork");
            skip(def, "fork", "other");
            skip(def, "fork", "sub");
            skip(def, "sub_start", "inner");
            skip(def, "inner", "sub_end");
            skip(def, "sub", "join");
            skip(def, "other", "join");
            skip(def, "join", "end");
            Instance instance = FlowEngine.insService().start("biz-parent", "summary_parent", TestFlows.context("zhangsan"));
            Task inner = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(t -> "inner".equals(t.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(inner.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            Instance saved = FlowEngine.insService().getById(instance.getId());
            assertEquals("other", saved.getNodeCode());
            assertChartPending(saved.getDefJson(), "other");
        }
    }

    private static void assertChartPending(String json, String nodeCode) {
        DefJson chart = FlowEngine.jsonConvert.strToBean(json, DefJson.class);
        assertEquals(ChartStatus.TO_DO.getKey(), chart.getNodeList().stream()
            .filter(n -> nodeCode.equals(n.getNodeCode())).findFirst().orElseThrow().getStatus(), nodeCode);
    }

    @Test
    void internalParallelSplitWaitsForJoinBeforeCompletingEmbeddedScope() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildInternalParallel("embedded_parallel");
            Instance instance = FlowEngine.insService().start("biz-par", "embedded_parallel",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType()))
                .findFirst().orElseThrow();
            List<Task> active = FlowEngine.taskService().getByInsId(instance.getId());
            Task branchA = active.stream().filter(t -> "branch_a".equals(t.getNodeCode())).findFirst().orElseThrow();
            Task branchB = active.stream().filter(t -> "branch_b".equals(t.getNodeCode())).findFirst().orElseThrow();
            assertEquals(embedded.getId(), branchA.getExecutionId());
            assertEquals(embedded.getId(), branchB.getExecutionId());

            FlowEngine.taskService().execute(branchA.getId(), TestFlows.context("zhangsan"),
                SkipType.PASS.getKey());
            List<Task> afterA = FlowEngine.taskService().getByInsId(instance.getId());
            assertTrue(afterA.stream().noneMatch(t -> "inner_after".equals(t.getNodeCode())));
            ExecutionScope embeddedAfterA = FlowEngine.executionScopeService().getById(embedded.getId());
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, embeddedAfterA.getStatus());
            assertTrue(embeddedAfterA.getActiveCount() > 0);

            FlowEngine.taskService().execute(branchB.getId(), TestFlows.context("zhangsan"),
                SkipType.PASS.getKey());
            Task innerAfter = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "inner_after".equals(t.getNodeCode())).findFirst().orElseThrow();
            assertEquals(embedded.getId(), innerAfter.getExecutionId());
            FlowEngine.taskService().execute(innerAfter.getId(), TestFlows.context("zhangsan"),
                SkipType.PASS.getKey());

            ExecutionScope completedEmbedded = FlowEngine.executionScopeService().getById(embedded.getId());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, completedEmbedded.getStatus());
            assertEquals(0, completedEmbedded.getActiveCount());
            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertEquals("root_end", finished.getNodeCode());
            assertTrue(FlowEngine.taskService().getByInsId(instance.getId()).isEmpty());
        }
    }

    @Test
    void repeatedContainerEntryCreatesDistinctEmbeddedExecutions() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildRepeated("embedded_repeat");
            WorkflowContext startContext = TestFlows.context("zhangsan");
            startContext.setVariables(new java.util.HashMap<>(java.util.Map.of("again", "yes")));
            Instance instance = FlowEngine.insService().start("biz-repeat", "embedded_repeat", startContext);
            List<ExecutionScope> firstScopes = harness.executionScopeDao.selectByInstanceId(instance.getId());
            List<ExecutionScope> firstEmbedded = firstScopes.stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType())).toList();
            assertEquals(1, firstEmbedded.size());
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, firstEmbedded.get(0).getStatus());

            Task firstInner = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "inner".equals(t.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(firstInner.getId(), TestFlows.context("zhangsan"),
                SkipType.PASS.getKey());

            List<ExecutionScope> secondScopes = harness.executionScopeDao.selectByInstanceId(instance.getId());
            List<ExecutionScope> embeddedScopes = secondScopes.stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType())).toList();
            assertEquals(2, embeddedScopes.size());
            assertEquals(1, embeddedScopes.stream().filter(s -> FlowCons.EXEC_STATUS_COMPLETED.equals(s.getStatus())).count());
            ExecutionScope secondEmbedded = embeddedScopes.stream()
                .filter(s -> FlowCons.EXEC_STATUS_ACTIVE.equals(s.getStatus())).findFirst().orElseThrow();
            Task secondInner = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "inner".equals(t.getNodeCode())).findFirst().orElseThrow();
            assertEquals(secondEmbedded.getId(), secondInner.getExecutionId());

            WorkflowContext finishContext = TestFlows.context("zhangsan");
            finishContext.setVariables(new java.util.HashMap<>(java.util.Map.of("again", "no")));
            FlowEngine.taskService().execute(secondInner.getId(), finishContext, SkipType.PASS.getKey());

            ExecutionScope secondAfter = FlowEngine.executionScopeService().getById(secondEmbedded.getId());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, secondAfter.getStatus());
            assertEquals(0, secondAfter.getActiveCount());
            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertEquals("root_end", finished.getNodeCode());
            assertTrue(FlowEngine.taskService().getByInsId(instance.getId()).isEmpty());
        }
    }

    @Test
    void internalRejectStaysWithinEmbeddedScopeAndCanComplete() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildInternalReject("embedded_reject");
            Instance instance = FlowEngine.insService().start("biz-rej", "embedded_reject",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType()))
                .findFirst().orElseThrow();
            Task ownerBefore = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "sub".equals(t.getNodeCode())).findFirst().orElseThrow();
            Task first = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "first".equals(t.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(first.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            Task second = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "second".equals(t.getNodeCode())).findFirst().orElseThrow();
            assertEquals(embedded.getId(), second.getExecutionId());
            assertChartPending(FlowEngine.chartService().chartMetadataByExecution(instance.getId(), embedded.getId()),
                "second");

            FlowEngine.taskService().execute(second.getId(), TestFlows.context("zhangsan"), SkipType.REJECT.getKey());
            Task firstAgain = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "first".equals(t.getNodeCode())).findFirst().orElseThrow();
            assertEquals(embedded.getId(), firstAgain.getExecutionId());
            assertChartPending(FlowEngine.chartService().chartMetadataByExecution(instance.getId(), embedded.getId()),
                "first");
            assertEquals(FlowStatus.BACK.getKey(), firstAgain.getFlowStatus());
            Task ownerAfter = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "sub".equals(t.getNodeCode())).findFirst().orElseThrow();
            assertEquals(ownerBefore.getId(), ownerAfter.getId());
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE,
                FlowEngine.executionScopeService().getById(embedded.getId()).getStatus());

            FlowEngine.taskService().execute(firstAgain.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            Task secondAgain = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "second".equals(t.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(secondAgain.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());

            assertEquals(FlowCons.EXEC_STATUS_COMPLETED,
                FlowEngine.executionScopeService().getById(embedded.getId()).getStatus());
            Instance finished = FlowEngine.insService().getById(instance.getId());
            assertEquals(FlowStatus.FINISHED.getKey(), finished.getFlowStatus());
            assertEquals("root_end", finished.getNodeCode());
            assertTrue(FlowEngine.taskService().getByInsId(instance.getId()).isEmpty());
        }
    }

    private static ExecutionScope onlyRoot(Long instanceId) {
        return FlowEngine.executionScopeService().listByInstanceId(instanceId).stream()
            .filter(s -> FlowCons.EXECUTION_TYPE_ROOT.equals(s.getExecutionType()))
            .findFirst().orElseThrow();
    }

    private static Definition newPublished(String code) {
        Definition def = FlowEngine.newDef().setFlowCode(code).setFlowName(code)
            .setVersion("1").setIsPublish(PublishStatus.PUBLISHED.getKey())
            .setActivityStatus(ActivityStatus.ACTIVITY.getKey());
        FlowEngine.defService().save(def);
        return def;
    }

    private static Definition buildSingleLayer(String code) {
        Definition def = newPublished(code);
        node(def, "root_start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, CONFIG);
        node(def, "root_end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "root_start", "sub");
        skip(def, "sub", "root_end");
        skip(def, "sub_start", "inner");
        skip(def, "inner", "sub_end");
        return def;
    }

    private static Definition buildNested(String code) {
        Definition def = newPublished(code);
        node(def, "root_start", NodeType.START.getKey(), null, null);
        node(def, "outer", NodeType.BETWEEN.getKey(), null,
            "{\"embeddedSubProcess\":{\"startNodeCode\":\"outer_start\",\"endNodeCode\":\"outer_end\"}}");
        node(def, "root_end", NodeType.END.getKey(), null, null);
        node(def, "outer_start", NodeType.START.getKey(), "outer", null);
        node(def, "inner_sub", NodeType.BETWEEN.getKey(), "outer", CONFIG);
        node(def, "outer_end", NodeType.END.getKey(), "outer", null);
        node(def, "sub_start", NodeType.START.getKey(), "inner_sub", null);
        node(def, "inner_task", NodeType.BETWEEN.getKey(), "inner_sub", null);
        node(def, "sub_end", NodeType.END.getKey(), "inner_sub", null);
        skip(def, "root_start", "outer");
        skip(def, "outer", "root_end");
        skip(def, "outer_start", "inner_sub");
        skip(def, "inner_sub", "outer_end");
        skip(def, "sub_start", "inner_task");
        skip(def, "inner_task", "sub_end");
        return def;
    }

    private static Definition buildInternalParallel(String code) {
        Definition def = newPublished(code);
        node(def, "root_start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, CONFIG);
        node(def, "root_end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "split", NodeType.PARALLEL.getKey(), "sub", null);
        node(def, "branch_a", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "branch_b", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "join", NodeType.PARALLEL.getKey(), "sub", null);
        node(def, "inner_after", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "root_start", "sub");
        skip(def, "sub", "root_end");
        skip(def, "sub_start", "split");
        skip(def, "split", "branch_a");
        skip(def, "split", "branch_b");
        skip(def, "branch_a", "join");
        skip(def, "branch_b", "join");
        skip(def, "join", "inner_after");
        skip(def, "inner_after", "sub_end");
        return def;
    }

    private static Definition buildRepeated(String code) {
        Definition def = newPublished(code);
        node(def, "root_start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, CONFIG);
        node(def, "route", NodeType.SERIAL.getKey(), null, null);
        node(def, "root_end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "root_start", "sub");
        skip(def, "sub", "route");
        skip(def, "route", "sub", "eq@@again|yes");
        skip(def, "route", "root_end", "eq@@again|no");
        skip(def, "sub_start", "inner");
        skip(def, "inner", "sub_end");
        return def;
    }

    private static Definition buildInternalReject(String code) {
        Definition def = newPublished(code);
        node(def, "root_start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, CONFIG);
        node(def, "root_end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "first", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "second", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "root_start", "sub");
        skip(def, "sub", "root_end");
        skip(def, "sub_start", "first");
        skip(def, "first", "second");
        skip(def, "second", "sub_end");
        FlowEngine.skipService().save(FlowEngine.newSkip().setDefinitionId(def.getId())
            .setNowNodeCode("second").setNextNodeCode("first")
            .setNowNodeType(NodeType.BETWEEN.getKey()).setNextNodeType(NodeType.BETWEEN.getKey())
            .setSkipName("second_first_reject").setSkipType(SkipType.REJECT.getKey()));
        return def;
    }

    private static Definition buildTerminate(String code) {
        Definition def = newPublished(code);
        node(def, "root_start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, CONFIG);
        node(def, "root_end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "inner_task", NodeType.BETWEEN.getKey(), "sub", null);
        node(def, "inner_term", NodeType.BETWEEN.getKey(), "sub", null);
        Node term = FlowEngine.nodeService().getByDefIdAndNodeCode(def.getId(), "inner_term");
        term.setEventType(EventType.TERMINATE_END.getValue());
        FlowEngine.nodeService().updateById(term);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "root_start", "sub");
        skip(def, "sub", "root_end");
        skip(def, "sub_start", "inner_task");
        skip(def, "inner_task", "inner_term");
        skip(def, "inner_term", "sub_end");
        return def;
    }

    private static void node(Definition def, String code, int type, String scope, String config) {
        Node node = FlowEngine.newNode().setDefinitionId(def.getId()).setNodeCode(code).setNodeName(code)
            .setNodeType(type).setNodeRatio("0").setPermissionFlag(type == NodeType.BETWEEN.getKey()
                && scope != null && scope.startsWith("sub") ? "zhangsan" : null)
            .setNodeConfig(config).setScopeNodeCode(scope);
        FlowEngine.nodeService().save(node);
    }

    private static void skip(Definition def, String from, String to) {
        skip(def, from, to, null);
    }

    private static void skip(Definition def, String from, String to, String condition) {
        FlowEngine.skipService().save(FlowEngine.newSkip().setDefinitionId(def.getId())
            .setNowNodeCode(from).setNextNodeCode(to).setNowNodeType(1).setNextNodeType(1)
            .setSkipName(from + "_" + to).setSkipType(SkipType.PASS.getKey())
            .setSkipCondition(condition));
    }
}
