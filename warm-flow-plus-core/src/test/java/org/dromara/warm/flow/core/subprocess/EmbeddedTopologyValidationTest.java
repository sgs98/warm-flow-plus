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

import org.dromara.warm.flow.core.dto.FlowCombine;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Skip;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.enums.SkipType;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.entity.TestDefinition;
import org.dromara.warm.flow.core.test.entity.TestNode;
import org.dromara.warm.flow.core.test.entity.TestSkip;
import org.dromara.warm.flow.core.utils.FlowConfigUtil;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置子流程拓扑与配置发布校验测试。
 *
 * @author may
 */
class EmbeddedTopologyValidationTest {

    private static final String CONFIG = "{\"embeddedSubProcess\":{\"startNodeCode\":\"sub_start\","
        + "\"endNodeCode\":\"sub_end\"}}";

    @Test
    void validEmbeddedSubProcessPasses() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            FlowCombine combine = validGraph();
            assertDoesNotThrow(() -> validate(combine));
        }
    }

    @Test
    void eventAndEmbeddedAreMutuallyExclusiveAndLegacyCallActivityRejected() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            FlowCombine combine = validGraph();
            Node container = find(combine, "sub");
            container.setEventType(EventType.TIMER_CATCH.getValue());
            assertThrows(FlowException.class, () -> validate(combine));

            FlowCombine second = validGraph();
            Node sub = find(second, "sub");
            sub.setNodeConfig("{\"callActivity\":{\"subFlowCode\":\"x\"}}");
            FlowException ex = assertThrows(FlowException.class, () -> validate(second));
            assertTrue(ex.getMessage().contains("外置子流程功能已移除"));
        }
    }

    @Test
    void containerRequiresExactlyOneInternalStartAndEnd() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            FlowCombine missingStart = validGraph();
            removeNode(missingStart, "sub_start");
            assertThrows(FlowException.class, () -> validate(missingStart));

            FlowCombine extraEnd = validGraph();
            extraEnd.getAllNodes().add(node("sub_end_2", NodeType.END.getKey(), "sub"));
            assertThrows(FlowException.class, () -> validate(extraEnd));
        }
    }

    @Test
    void crossScopeEdgeAndSelfContainmentAreRejected() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            FlowCombine cross = validGraph();
            cross.getAllSkips().add(skip("root_end", "inner"));
            assertThrows(FlowException.class, () -> validate(cross));

            FlowCombine self = validGraph();
            find(self, "sub").setScopeNodeCode("sub");
            assertThrows(FlowException.class, () -> validate(self));

            FlowCombine cycle = validGraph();
            Node outer = node("outer", NodeType.BETWEEN.getKey(), null);
            outer.setNodeConfig("{\"embeddedSubProcess\":{\"startNodeCode\":\"outer_start\","
                + "\"endNodeCode\":\"outer_end\"}}");
            Node innerContainer = node("inner_c", NodeType.BETWEEN.getKey(), "outer");
            innerContainer.setNodeConfig("{\"embeddedSubProcess\":{\"startNodeCode\":\"inner_c_start\","
                + "\"endNodeCode\":\"inner_c_end\"}}");
            find(cycle, "sub").setScopeNodeCode("outer");
            cycle.getAllNodes().add(outer);
            cycle.getAllNodes().add(innerContainer);
            cycle.getAllNodes().add(node("outer_start", NodeType.START.getKey(), "outer"));
            cycle.getAllNodes().add(node("outer_end", NodeType.END.getKey(), "outer"));
            cycle.getAllSkips().add(skip("outer_start", "outer_end"));
            cycle.getAllSkips().add(skip("outer_start", "sub"));
            // 让 sub 作为 outer 的内部节点接入 outer 起止，但 outer 自身又挂在 inner_c 下形成祖先环
            outer.setScopeNodeCode("inner_c");
            assertThrows(FlowException.class, () -> validate(cycle));
        }
    }

    @Test
    void containerBoundaryMustBeInterruptingErrorOrTimer() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            FlowCombine message = validGraph();
            Node boundary = node("b1", NodeType.BETWEEN.getKey(), null)
                .setEventType(EventType.MESSAGE_BOUNDARY.getValue())
                .setEventName("m")
                .setAttachedToNodeCode("sub")
                .setInterrupting(true);
            message.getAllNodes().add(boundary);
            message.getAllSkips().add(skip("b1", "root_end"));
            assertThrows(FlowException.class, () -> validate(message));

            FlowCombine nonInterrupting = validGraph();
            nonInterrupting.getAllNodes().add(node("b2", NodeType.BETWEEN.getKey(), null)
                .setEventType(EventType.TIMER_BOUNDARY.getValue())
                .setAttachedToNodeCode("sub")
                .setInterrupting(false)
                .setNodeConfig("{\"timer\":{\"triggerType\":\"AFTER\",\"triggerInterval\":\"PT1H\"}}"));
            nonInterrupting.getAllSkips().add(skip("b2", "root_end"));
            assertThrows(FlowException.class, () -> validate(nonInterrupting));

            FlowCombine ok = validGraph();
            ok.getAllNodes().add(node("b3", NodeType.BETWEEN.getKey(), null)
                .setEventType(EventType.ERROR_BOUNDARY.getValue())
                .setEventName("E")
                .setAttachedToNodeCode("sub")
                .setInterrupting(true));
            ok.getAllSkips().add(skip("b3", "root_end"));
            assertDoesNotThrow(() -> validate(ok));
        }
    }

    @Test
    void parallelOrInclusiveJoinGatewayInCycleIsRejectedButSerialCycleAllowed() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            FlowCombine parallel = cycleGraph(NodeType.PARALLEL.getKey());
            FlowException error = assertThrows(FlowException.class,
                () -> validate(parallel));
            assertTrue(error.getMessage().contains("汇聚网关"));

            FlowCombine inclusive = cycleGraph(NodeType.INCLUSIVE.getKey());
            assertThrows(FlowException.class, () -> validate(inclusive));

            FlowCombine serial = cycleGraph(NodeType.SERIAL.getKey());
            assertDoesNotThrow(() -> validate(serial));
        }
    }

    private static void validate(FlowCombine combine) {
        for (Node node : combine.getAllNodes()) {
            node.setSkipList(new ArrayList<>());
        }
        java.util.Map<String, Node> byCode = new java.util.HashMap<>();
        combine.getAllNodes().forEach(n -> byCode.put(n.getNodeCode(), n));
        for (Skip skip : combine.getAllSkips()) {
            Node source = byCode.get(skip.getNowNodeCode());
            if (source != null) {
                source.getSkipList().add(skip);
            }
        }
        FlowConfigUtil.validateGraph(combine);
    }

    private static FlowCombine validGraph() {
        FlowCombine combine = baseCombine();
        combine.getAllNodes().add(node("root_start", NodeType.START.getKey(), null));
        combine.getAllNodes().add(node("sub", NodeType.BETWEEN.getKey(), null).setNodeConfig(CONFIG));
        combine.getAllNodes().add(node("root_end", NodeType.END.getKey(), null));
        combine.getAllNodes().add(node("sub_start", NodeType.START.getKey(), "sub"));
        combine.getAllNodes().add(node("inner", NodeType.BETWEEN.getKey(), "sub"));
        combine.getAllNodes().add(node("sub_end", NodeType.END.getKey(), "sub"));
        combine.getAllSkips().add(skip("root_start", "sub"));
        combine.getAllSkips().add(skip("sub", "root_end"));
        combine.getAllSkips().add(skip("sub_start", "inner"));
        combine.getAllSkips().add(skip("inner", "sub_end"));
        return combine;
    }

    private static FlowCombine cycleGraph(int gatewayType) {
        FlowCombine combine = validGraph();
        combine.getAllNodes().add(node("split", NodeType.PARALLEL.getKey(), null));
        combine.getAllNodes().add(node("A", NodeType.BETWEEN.getKey(), null));
        combine.getAllNodes().add(node("B", NodeType.BETWEEN.getKey(), null));
        combine.getAllNodes().add(node("J", gatewayType, null));
        combine.getAllSkips().add(skip("sub", "split"));
        combine.getAllSkips().add(skip("split", "A"));
        combine.getAllSkips().add(skip("split", "B"));
        combine.getAllSkips().add(skip("A", "J"));
        combine.getAllSkips().add(skip("B", "J"));
        combine.getAllSkips().add(skip("J", "A"));
        combine.getAllSkips().add(skip("J", "root_end"));
        return combine;
    }

    private static FlowCombine baseCombine() {
        FlowCombine combine = new FlowCombine();
        TestDefinition definition = new TestDefinition();
        definition.setId(1L);
        definition.setFlowCode("subprocess_test");
        definition.setFlowName("子流程校验");
        combine.setDefinition(definition);
        combine.setAllNodes(new ArrayList<>());
        combine.setAllSkips(new ArrayList<>());
        return combine;
    }

    private static TestNode node(String code, int type, String scope) {
        return new TestNode().setId((long) Math.abs(code.hashCode()) + 1)
            .setDefinitionId(1L)
            .setNodeCode(code)
            .setNodeName(code)
            .setNodeType(type)
            .setNodeRatio("0")
            .setScopeNodeCode(scope);
    }

    private static Skip skip(String from, String to) {
        return new TestSkip().setNowNodeCode(from).setNextNodeCode(to)
            .setNowNodeType(1).setNextNodeType(1).setSkipType(SkipType.PASS.getKey());
    }

    private static Node find(FlowCombine combine, String code) {
        return combine.getAllNodes().stream().filter(n -> code.equals(n.getNodeCode())).findFirst().orElseThrow();
    }

    private static void removeNode(FlowCombine combine, String code) {
        List<Node> nodes = new ArrayList<>(combine.getAllNodes());
        nodes.removeIf(n -> code.equals(n.getNodeCode()));
        combine.setAllNodes(nodes);
        combine.setAllSkips(new ArrayList<>(combine.getAllSkips().stream()
            .filter(s -> !code.equals(s.getNowNodeCode()) && !code.equals(s.getNextNodeCode())).toList()));
    }
}
