/*
 *    Copyright 2026, may (1742057357@qq.com).
 *    Licensed under the Apache License, Version 2.0.
 */
package org.dromara.warm.flow.core.subprocess;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.capability.FlowCapability;
import org.dromara.warm.flow.core.capability.FlowCapabilityRegistry;
import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.dto.DefJson;
import org.dromara.warm.flow.core.dto.NodeJson;
import org.dromara.warm.flow.core.dto.PathWayData;
import org.dromara.warm.flow.core.entity.Definition;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.enums.ActivityStatus;
import org.dromara.warm.flow.core.enums.ChartStatus;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.TestFlows;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置子流程 invocation 运行图元数据测试。
 *
 * @author may
 */
class SubProcessChartMetadataTest {

    private static void enable() {
        WarmFlow config = new WarmFlow();
        config.setTimerEnabled(false);
        FlowEngine.setFlowConfig(config);
        FlowCapabilityRegistry.registerAll(FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1, FlowCapability.SUB_PROCESS_RUNTIME_V1);
    }

    @Test
    void enterEmbeddedScopeResetsStaleInnerStatusesAndKeepsRootProgress() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            enable();
            String metadata = "{\"nodeList\":["
                + "{\"nodeCode\":\"root_start\",\"nodeType\":0,\"status\":2,\"scopeNodeCode\":null,\"skipList\":[{\"nowNodeCode\":\"root_start\",\"nextNodeCode\":\"sub\",\"skipType\":\"PASS\",\"status\":2}]},"
                + "{\"nodeCode\":\"sub\",\"nodeType\":1,\"status\":1,\"scopeNodeCode\":null,\"skipList\":[{\"nowNodeCode\":\"sub\",\"nextNodeCode\":\"root_end\",\"skipType\":\"PASS\",\"status\":0}]},"
                + "{\"nodeCode\":\"root_end\",\"nodeType\":2,\"status\":0,\"scopeNodeCode\":null,\"skipList\":[]},"
                + "{\"nodeCode\":\"inner\",\"nodeType\":1,\"status\":2,\"scopeNodeCode\":\"sub\",\"skipList\":[{\"nowNodeCode\":\"inner\",\"nextNodeCode\":\"sub_end\",\"skipType\":\"PASS\",\"status\":2}]},"
                + "{\"nodeCode\":\"sub_end\",\"nodeType\":2,\"status\":2,\"scopeNodeCode\":\"sub\",\"skipList\":[]}]}";
            String reset = FlowEngine.chartService().enterEmbeddedScope(metadata, "sub", List.of("inner", "sub_end"));
            DefJson def = FlowEngine.jsonConvert.strToBean(reset, DefJson.class);
            NodeJson rootStart = node(def, "root_start");
            NodeJson sub = node(def, "sub");
            NodeJson inner = node(def, "inner");
            assertEquals(ChartStatus.DONE.getKey(), rootStart.getStatus());
            assertEquals(ChartStatus.TO_DO.getKey(), sub.getStatus());
            assertEquals(ChartStatus.NOT_DONE.getKey(), inner.getStatus());
            assertEquals(ChartStatus.NOT_DONE.getKey(), inner.getSkipList().get(0).getStatus());
        }
    }

    @Test
    void resetSubProcessScopesClearsInnerStatusesAndKeepsRootProgress() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            enable();
            String metadata = "{\"nodeList\":["
                + "{\"nodeCode\":\"root_start\",\"nodeType\":0,\"status\":2,\"scopeNodeCode\":null,\"skipList\":[]},"
                + "{\"nodeCode\":\"sub\",\"nodeType\":1,\"status\":2,\"scopeNodeCode\":null,\"skipList\":[]},"
                + "{\"nodeCode\":\"inner\",\"nodeType\":1,\"status\":2,\"scopeNodeCode\":\"sub\",\"skipList\":[{\"nowNodeCode\":\"inner\",\"nextNodeCode\":\"sub_end\",\"skipType\":\"PASS\",\"status\":2}]},"
                + "{\"nodeCode\":\"sub_end\",\"nodeType\":2,\"status\":2,\"scopeNodeCode\":\"sub\",\"skipList\":[]}]}";
            String reset = FlowEngine.chartService().resetSubProcessScopes(metadata);
            DefJson def = FlowEngine.jsonConvert.strToBean(reset, DefJson.class);
            assertEquals(ChartStatus.DONE.getKey(), node(def, "root_start").getStatus());
            assertEquals(ChartStatus.DONE.getKey(), node(def, "sub").getStatus());
            assertEquals(ChartStatus.NOT_DONE.getKey(), node(def, "inner").getStatus());
            assertEquals(ChartStatus.NOT_DONE.getKey(), node(def, "inner").getSkipList().get(0).getStatus());
        }
    }

    @Test
    void interruptClearsNestedTodosButPreservesParallelSiblingAndUnvisitedNodes() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            enable();
            PathWayData path = new PathWayData().setInsId(1L).setSkipType(SkipType.PASS.getKey()).setDefJson("""
                {"nodeList":[
                  {"nodeCode":"inner","scopeNodeCode":"nested","status":1},
                  {"nodeCode":"nested","scopeNodeCode":"sub","status":1},
                  {"nodeCode":"later","scopeNodeCode":"sub","status":0},
                  {"nodeCode":"sub","status":1},
                  {"nodeCode":"sibling","status":1},
                  {"nodeCode":"boundary","status":0}
                ]}
                """);
            path.getPathWayNodes().add(FlowEngine.newNode().setNodeCode("boundary")
                .setEventType("ERROR_BOUNDARY").setInterrupting(true).setAttachedToNodeCode("sub"));
            DefJson chart = FlowEngine.jsonConvert.strToBean(FlowEngine.chartService().skipMetadata(path), DefJson.class);
            for (String code : List.of("sub", "nested", "inner", "boundary")) {
                assertEquals(ChartStatus.DONE.getKey(), node(chart, code).getStatus(), code);
            }
            assertEquals(ChartStatus.TO_DO.getKey(), node(chart, "sibling").getStatus());
            assertEquals(ChartStatus.NOT_DONE.getKey(), node(chart, "later").getStatus());
        }
    }

    @Test
    void executionOptionsPreserveLongIdsForJavaAndBrowser() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enable();
            long id = 2_000_000_000_000_000_123L;
            harness.executionScopeDao.save(FlowEngine.newExecutionScope().setId(id).setInstanceId(1L));
            var option = FlowEngine.chartService().executions(1L).get(0);
            assertEquals(id, option.get("id"));
            assertEquals("2000000000000000123", option.get("idStr"));
        }
    }

    @Test
    void chartMetadataByExecutionColorsEachInvocationIndependently() {
        try (FlowTestHarness harness = new FlowTestHarness()) {
            enable();
            build("chart_flow");
            Instance instance = FlowEngine.insService().start("biz-chart", "chart_flow",
                TestFlows.context("zhangsan"));
            ExecutionScope embedded = harness.executionScopeDao.selectByInstanceId(instance.getId()).stream()
                .filter(s -> FlowCons.EXECUTION_TYPE_EMBEDDED.equals(s.getExecutionType()))
                .findFirst().orElseThrow();
            DefJson runningView = FlowEngine.jsonConvert.strToBean(
                FlowEngine.chartService().chartMetadataByExecution(instance.getId(), embedded.getId()), DefJson.class);
            assertEquals(ChartStatus.TO_DO.getKey(), node(runningView, "inner").getStatus());
            assertEquals(ChartStatus.NOT_DONE.getKey(), node(runningView, "root_start").getStatus());

            Task inner = FlowEngine.taskService().getByInsId(instance.getId()).stream()
                .filter(t -> "inner".equals(t.getNodeCode())).findFirst().orElseThrow();
            FlowEngine.taskService().execute(inner.getId(), TestFlows.context("lisi"), SkipType.PASS.getKey());

            DefJson historyView = FlowEngine.jsonConvert.strToBean(
                FlowEngine.chartService().chartMetadataByExecution(instance.getId(), embedded.getId()), DefJson.class);
            assertEquals(ChartStatus.DONE.getKey(), node(historyView, "inner").getStatus());
            assertTrue(FlowEngine.chartService().executions(instance.getId()).stream()
                .anyMatch(e -> embedded.getId().equals(e.get("id"))));
            assertTrue(FlowEngine.chartService().executions(instance.getId()).stream()
                    .anyMatch(e -> FlowCons.EXECUTION_TYPE_ROOT.equals(e.get("executionType"))));
        }
    }

    private static NodeJson node(DefJson def, String code) {
        return def.getNodeList().stream().filter(n -> code.equals(n.getNodeCode())).findFirst().orElseThrow();
    }

    private static void build(String code) {
        Definition def = FlowEngine.newDef().setFlowCode(code).setFlowName(code).setVersion("1")
            .setActivityStatus(ActivityStatus.ACTIVITY.getKey());
        FlowEngine.defService().save(def);
        node(def, "root_start", NodeType.START.getKey(), null, null, null);
        node(def, "sub", NodeType.BETWEEN.getKey(), null, null,
            "{\"embeddedSubProcess\":{\"startNodeCode\":\"sub_start\",\"endNodeCode\":\"sub_end\"}}");
        node(def, "root_end", NodeType.END.getKey(), null, null, null);
        node(def, "sub_start", NodeType.START.getKey(), null, "sub", null);
        node(def, "inner", NodeType.BETWEEN.getKey(), "lisi", "sub", null);
        node(def, "sub_end", NodeType.END.getKey(), null, "sub", null);
        skip(def, "root_start", "sub");
        skip(def, "sub", "root_end");
        skip(def, "sub_start", "inner");
        skip(def, "inner", "sub_end");
        FlowEngine.defService().publish(def.getId());
    }

    private static void node(Definition def, String code, int type, String handler, String scope,
                             String config) {
        Node node = FlowEngine.newNode().setDefinitionId(def.getId()).setNodeCode(code).setNodeName(code)
            .setNodeType(type).setNodeRatio("0").setPermissionFlag(handler).setScopeNodeCode(scope)
            .setNodeConfig(config);
        FlowEngine.nodeService().save(node);
    }

    private static void skip(Definition def, String from, String to) {
        FlowEngine.skipService().save(FlowEngine.newSkip().setDefinitionId(def.getId())
            .setNowNodeCode(from).setNextNodeCode(to).setNowNodeType(1).setNextNodeType(1)
            .setSkipName(from + "_" + to).setSkipType(SkipType.PASS.getKey()));
    }
}
