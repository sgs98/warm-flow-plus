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
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.ActivityStatus;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.PublishStatus;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.spi.GlobalListener;
import org.dromara.warm.flow.core.spi.Listener;
import org.dromara.warm.flow.core.spi.ListenerVariable;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.TestFlows;
import org.dromara.warm.flow.core.workflow.command.CompleteCommand;
import org.dromara.warm.flow.core.workflow.command.StartCommand;
import org.dromara.warm.flow.core.workflow.context.OperatorContext;
import org.dromara.warm.flow.core.workflow.result.WorkflowResult;
import org.dromara.warm.flow.core.workflow.result.WorkflowTaskView;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置子流程低优先级契约回归测试：任务视图作用域字段与容器监听来源。
 *
 * @author may
 */
class SubProcessLowPriorityFixTest {

    private static final String CONFIG = "{\"embeddedSubProcess\":{\"startNodeCode\":\"sub_start\","
        + "\"endNodeCode\":\"sub_end\"}}";

    private static void enableSubProcess() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);
        FlowCapabilityRegistry.registerAll(FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1, FlowCapability.SUB_PROCESS_RUNTIME_V1);
    }

    @Test
    void workflowTaskViewExposesExecutionId() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildSimple("view_scope");
            StartCommand command = new StartCommand();
            command.setBusinessId("biz-view-scope");
            command.setFlowCode("view_scope");
            OperatorContext operator = new OperatorContext("zhangsan");
            operator.setIgnorePermission(true);
            command.setOperator(operator);
            WorkflowResult result = FlowEngine.workflow().start(command);

            ExecutionScope embedded = FlowEngine.executionScopeService().listByInstanceId(result.getInstanceId())
                .stream().filter(scope -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType()))
                .findFirst().orElseThrow();
            WorkflowTaskView innerView = result.getCurrentTasks().stream()
                .filter(view -> "inner".equals(view.getNodeCode())).findFirst().orElseThrow();
            assertEquals(embedded.getId(), innerView.getExecutionId());
            assertEquals(List.of(innerView), result.getCurrentTasks());
        }
    }

    @Test
    void containerCannotBeCompletedEvenWhenSimulationIgnoresPermissions() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            buildSimple("owner_guard");
            Instance instance = FlowEngine.insService().start("biz-owner", "owner_guard", TestFlows.context("zhangsan"));
            Task owner = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(t -> "sub".equals(t.getNodeCode())).findFirst().orElseThrow();
            OperatorContext operator = new OperatorContext("zhangsan");
            operator.setIgnorePermission(true);
            CompleteCommand command = new CompleteCommand();
            command.setOperator(operator);
            command.setTaskId(owner.getId());
            int histories = harness.hisTaskDao.size();
            FlowException error = assertThrows(FlowException.class, () -> FlowEngine.workflow().complete(command));
            assertTrue(error.getMessage().contains("子流程容器"));
            assertThrows(FlowException.class, () -> FlowEngine.taskService().updateHandlers(owner.getId(),
                TestFlows.context("zhangsan"), List.of("lisi"), List.of(), "transfer"));
            assertEquals(histories, harness.hisTaskDao.size());
            assertEquals(2, TestFlows.pendingTasks(instance.getId()).size());
            assertTrue(harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .allMatch(scope -> FlowCons.EXEC_STATUS_ACTIVE.equals(scope.getStatus())));
        }
    }

    @Test
    void containerListenersCarrySubProcessSourceAndExecutionId() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            List<ListenerVariable> events = new ArrayList<>();
            AtomicBoolean startPersisted = new AtomicBoolean(false);
            harness.register(GlobalListener.class, new GlobalListener() {
                @Override
                public void start(ListenerVariable variable) {
                    if (variable.getNode() != null && "sub".equals(variable.getNode().getNodeCode())) {
                        startPersisted.set(variable.getTask() != null
                            && FlowEngine.taskService().getById(variable.getTask().getId()) != null
                            && variable.getInstance() != null
                            && FlowEngine.insService().getById(variable.getInstance().getId()) != null);
                    }
                    record(variable);
                }

                @Override
                public void finish(ListenerVariable variable) {
                    record(variable);
                }

                private void record(ListenerVariable variable) {
                    if (variable.getNode() != null && "sub".equals(variable.getNode().getNodeCode())) {
                        events.add(variable);
                    }
                }
            });
            FlowEngine.initGlobalListener();
            buildSimple("listener_source");
            Instance instance = FlowEngine.insService().start("biz-listener-source", "listener_source",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = FlowEngine.executionScopeService().listByInstanceId(instance.getId())
                .stream().filter(scope -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType()))
                .findFirst().orElseThrow();
            ListenerVariable startEvent = events.stream()
                .filter(event -> Listener.LISTENER_START.equals(event.getEventType())).findFirst().orElseThrow();
            assertEquals(Listener.SUB_PROCESS_START, startEvent.getSubProcessSource());
            assertEquals(embedded.getId(), startEvent.getExecutionId());
            assertEquals(1, startEvent.getAttempt());
            assertTrue(startPersisted.get(), "容器 start 监听器触发时实例与 owner task 应已落库");

            Task inner = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "inner".equals(task.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(inner.getId(), TestFlows.context("zhangsan"), SkipType.PASS.getKey());
            ListenerVariable finishEvent = events.stream()
                .filter(event -> Listener.LISTENER_FINISH.equals(event.getEventType())).findFirst().orElseThrow();
            assertEquals(Listener.SUB_PROCESS_PASS, finishEvent.getSubProcessSource());
            assertEquals(embedded.getId(), finishEvent.getExecutionId());
        }
    }

    @Test
    void containerCancelListenerCarriesCancelSource() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enableSubProcess();
            List<ListenerVariable> events = new ArrayList<>();
            harness.register(GlobalListener.class, new GlobalListener() {
                @Override
                public void finish(ListenerVariable variable) {
                    if (variable.getNode() != null && "sub".equals(variable.getNode().getNodeCode())) {
                        events.add(variable);
                    }
                }
            });
            FlowEngine.initGlobalListener();
            buildSimple("listener_cancel");
            Instance instance = FlowEngine.insService().start("biz-listener-cancel", "listener_cancel",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = FlowEngine.executionScopeService().listByInstanceId(instance.getId())
                .stream().filter(scope -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(scope.getExecutionType()))
                .findFirst().orElseThrow();
            Task owner = TestFlows.pendingTasks(instance.getId()).stream()
                .filter(task -> "sub".equals(task.getNodeCode())).findFirst().orElseThrow();

            FlowEngine.taskService().terminateByInstanceId(instance.getId(),
                TestFlows.context("zhangsan"));

            ListenerVariable finish = events.stream()
                .filter(event -> Listener.SUB_PROCESS_CANCEL.equals(event.getSubProcessSource()))
                .findFirst().orElseThrow();
            assertEquals(embedded.getId(), finish.getExecutionId());
            assertNotNull(finish.getTask());
            assertEquals(owner.getId(), finish.getTask().getId());
        }
    }

    private static void buildSimple(String code) {
        Definition def = FlowEngine.newDef().setFlowCode(code).setFlowName(code).setVersion("1")
            .setIsPublish(PublishStatus.PUBLISHED.getKey())
            .setActivityStatus(ActivityStatus.ACTIVITY.getKey());
        FlowEngine.defService().save(def);
        node(def, "start", NodeType.START.getKey(), null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, CONFIG);
        node(def, "end", NodeType.END.getKey(), null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "sub", "zhangsan");
        node(def, "sub_end", NodeType.END.getKey(), "sub", null);
        skip(def, "start", "sub");
        skip(def, "sub", "end");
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
