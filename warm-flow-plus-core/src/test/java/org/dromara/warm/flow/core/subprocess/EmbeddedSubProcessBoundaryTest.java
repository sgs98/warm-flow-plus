/*
 *    Copyright 2026, may (1742057357@qq.com).
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 *    you may not use this file except in compliance with the License.
 *    You may obtain a copy of the License at
 *
 *       https://www.apache.org/licenses/LICENSE-2.0
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 */
package org.dromara.warm.flow.core.subprocess;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.capability.FlowCapability;
import org.dromara.warm.flow.core.capability.FlowCapabilityRegistry;
import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.constant.EventCons;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.dto.DefJson;
import org.dromara.warm.flow.core.dto.NodeJson;
import org.dromara.warm.flow.core.entity.Definition;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.ActivityStatus;
import org.dromara.warm.flow.core.enums.ChartStatus;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.PublishStatus;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.service.impl.EventRuntimeHandler;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.TestFlows;
import org.dromara.warm.flow.core.timer.EventTaskHandler;
import org.dromara.warm.flow.core.timer.TimerWorkerId;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 容器边界错误 / 定时超时中断运行时测试。
 *
 * @author may
 */
class EmbeddedSubProcessBoundaryTest {

    private static final String CONFIG = "{\"embeddedSubProcess\":{\"startNodeCode\":\"sub_start\","
        + "\"endNodeCode\":\"sub_end\"}}";

    private static void enable() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);
        FlowCapabilityRegistry.registerAll(FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1, FlowCapability.SUB_PROCESS_RUNTIME_V1);
    }

    @Test
    void timerBoundaryCancelsEmbeddedAndResumesFromBoundaryExit() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enable();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            build("timer_boundary", EventType.TIMER_BOUNDARY, "{\"event\":{\"timerType\":\"AFTER\","
                + "\"timerValue\":\"PT1H\"}}", "after_timeout");
            Instance instance = FlowEngine.insService().start("biz-tb", "timer_boundary",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType()))
                .findFirst().orElseThrow();
            EventWait guard = waits(instance.getId(), "subTimer").stream()
                .filter(w -> EventCons.STATUS_WAITING.equals(w.getStatus())).findFirst().orElseThrow();
            assertEquals(embedded.getId(), guard.getExecutionId());

            String worker = TimerWorkerId.get();
            Date now = new Date();
            assertTrue(FlowEngine.eventWaitService().claimMessage(guard.getId(), guard.getVersion(), worker,
                now, new Date(now.getTime() + 60_000L)));
            FlowEngine.eventWaitService().processClaimedMessage(guard);

            ExecutionScope after = FlowEngine.executionScopeService().getById(embedded.getId());
            assertEquals(FlowCons.EXEC_STATUS_CANCELLED, after.getStatus());
            assertBoundaryChart(instance.getId(), "subTimer", "after_timeout");
            List<Task> tasks = FlowEngine.taskService().getByInsId(instance.getId());
            assertTrue(tasks.stream().noneMatch(t -> "inner".equals(t.getNodeCode())));
            assertTrue(tasks.stream().noneMatch(t -> "sub".equals(t.getNodeCode())));
            Task afterTask = tasks.stream().filter(t -> "after_timeout".equals(t.getNodeCode()))
                .findFirst().orElseThrow();
            ExecutionScope root = FlowEngine.executionScopeService().listByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_ROOT.equals(s.getExecutionType())).findFirst().orElseThrow();
            assertEquals(root.getId(), afterTask.getExecutionId());
            assertEquals(FlowCons.EXEC_STATUS_ACTIVE, root.getStatus());
            EventWait guardAfter = FlowEngine.eventWaitService().getById(guard.getId());
            assertTrue(guardAfter == null || !EventCons.STATUS_WAITING.equals(guardAfter.getStatus()));
        }
    }

    @Test
    void errorBoundaryCancelsEmbeddedWithErrorAndResumesBoundaryExit() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enable();
            harness.register(EventTaskHandler.class, new EventRuntimeHandler());
            build("error_boundary", EventType.ERROR_BOUNDARY, null, "after_error");
            Instance instance = FlowEngine.insService().start("biz-eb", "error_boundary",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType()))
                .findFirst().orElseThrow();
            EventWait guard = waits(instance.getId(), "subError").stream()
                .filter(w -> EventCons.STATUS_WAITING.equals(w.getStatus())).findFirst().orElseThrow();
            assertNotNull(guard);
            assertTrue(FlowEngine.eventWaitService().triggerErrorWait(guard, "E1", "boom"));

            ExecutionScope after = FlowEngine.executionScopeService().getById(embedded.getId());
            assertEquals(FlowCons.EXEC_STATUS_ERROR, after.getStatus());
            assertBoundaryChart(instance.getId(), "subError", "after_error");
            List<Task> tasks = FlowEngine.taskService().getByInsId(instance.getId());
            assertTrue(tasks.stream().noneMatch(t -> "inner".equals(t.getNodeCode())));
            assertTrue(tasks.stream().anyMatch(t -> "after_error".equals(t.getNodeCode())));
            assertFalse(tasks.stream().anyMatch(t -> "root_end".equals(t.getNodeCode())));
        }
    }

    private static void assertBoundaryChart(Long instanceId, String boundary, String exit) {
        String snapshot = FlowEngine.insService().getById(instanceId).getDefJson();
        List<NodeJson> nodes = FlowEngine.jsonConvert.strToBean(snapshot, DefJson.class).getNodeList();
        assertEquals(List.of(exit), nodes.stream().filter(n -> ChartStatus.isToDo(n.getStatus()))
            .map(NodeJson::getNodeCode).toList());
        for (String code : List.of("sub", "sub_start", "inner", boundary)) {
            NodeJson node = nodes.stream().filter(n -> code.equals(n.getNodeCode())).findFirst().orElseThrow();
            assertTrue(ChartStatus.isDone(node.getStatus()), code);
        }
    }

    private static List<EventWait> waits(Long instanceId, String nodeCode) {
        return FlowEngine.eventWaitService().list(FlowEngine.newEventWait().setInstanceId(instanceId))
            .stream().filter(w -> nodeCode.equals(w.getNodeCode())).toList();
    }

    private static void build(String code, EventType boundaryType, String boundaryConfig, String afterNode) {
        Definition def = FlowEngine.newDef().setFlowCode(code).setFlowName(code).setVersion("1")
            .setIsPublish(PublishStatus.PUBLISHED.getKey()).setActivityStatus(ActivityStatus.ACTIVITY.getKey());
        FlowEngine.defService().save(def);
        node(def, "root_start", NodeType.START.getKey(), null, "zhangsan", null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null, CONFIG, null);
        node(def, "root_end", NodeType.END.getKey(), null, null, null, null);
        node(def, "sub_start", NodeType.START.getKey(), "sub", null, null, null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "sub", "zhangsan", null, null);
        node(def, "sub_end", NodeType.END.getKey(), "sub", null, null, null);
        String boundaryCode = boundaryType == EventType.TIMER_BOUNDARY ? "subTimer" : "subError";
        node(def, boundaryCode, NodeType.BETWEEN.getKey(), null, null, boundaryConfig,
            boundaryType.getValue() + (boundaryType == EventType.ERROR_BOUNDARY ? ":E1" : ""));
        node(def, afterNode, NodeType.BETWEEN.getKey(), null, "zhangsan", null, null);
        skip(def, "root_start", "sub");
        skip(def, "sub", "root_end");
        skip(def, "sub_start", "inner");
        skip(def, "inner", "sub_end");
        skip(def, boundaryCode, afterNode);
    }

    private static void node(Definition def, String code, int type, String scope, String handler,
                             String config, String eventSpec) {
        Node node = FlowEngine.newNode().setDefinitionId(def.getId()).setNodeCode(code).setNodeName(code)
            .setNodeType(type).setNodeRatio("0").setPermissionFlag(handler).setNodeConfig(config)
            .setScopeNodeCode(scope);
        if (eventSpec != null) {
            if (eventSpec.startsWith("TIMER_BOUNDARY")) {
                node.setEventType(EventType.TIMER_BOUNDARY.getValue()).setAttachedToNodeCode("sub")
                    .setInterrupting(true);
            } else {
                node.setEventType(EventType.ERROR_BOUNDARY.getValue()).setAttachedToNodeCode("sub")
                        .setEventName("E1").setInterrupting(true);
            }
        }
        FlowEngine.nodeService().save(node);
    }

    private static void skip(Definition def, String from, String to) {
        FlowEngine.skipService().save(FlowEngine.newSkip().setDefinitionId(def.getId())
            .setNowNodeCode(from).setNextNodeCode(to).setNowNodeType(1).setNextNodeType(1)
            .setSkipName(from + "_" + to).setSkipType(SkipType.PASS.getKey()));
    }
}
