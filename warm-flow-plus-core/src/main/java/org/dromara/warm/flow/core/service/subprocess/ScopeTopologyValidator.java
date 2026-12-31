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
package org.dromara.warm.flow.core.service.subprocess;

import org.dromara.warm.flow.core.dto.FlowCombine;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Skip;
import org.dromara.warm.flow.core.enums.EventType;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.utils.StringUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 定义发布 / 保存期的内置子流程作用域拓扑校验器。
 * <p>
 * 按 {@code flow_node.scope_node_code} 划分作用域，校验根与各容器内唯一 START/END、
 * 跨作用域连线、容器自包含 / 祖先环、内部可达性、容器边界事件类型，并对每个作用域
 * 分别执行 Tarjan SCC 检测，拒绝并行 / 包容汇聚网关处于回环 SCC 中。
 *
 * @author may
 */
public final class ScopeTopologyValidator {

    private ScopeTopologyValidator() {
    }

    /**
     * 校验流程图中的内置子流程作用域拓扑；未声明任何作用域 / 内置容器时快速返回。
     *
     * @param combine 定义图
     */
    public static void validate(FlowCombine combine) {
        List<Node> nodes = combine == null || combine.getAllNodes() == null
            ? Collections.emptyList() : combine.getAllNodes();
        boolean hasEmbedded = nodes.stream().anyMatch(node -> StringUtils.isNotEmpty(node.getScopeNodeCode())
            || EmbeddedSubProcessConfig.isDeclared(node));
        if (!hasEmbedded) {
            // 传统无内置子流程定义保持既有校验与并发语义零回归
            return;
        }
        List<Skip> skips = combine.getAllSkips() == null ? Collections.emptyList() : combine.getAllSkips();
        Map<String, Node> nodeMap = new LinkedHashMap<>();
        for (Node node : nodes) {
            nodeMap.put(node.getNodeCode(), node);
        }

        // 1. 节点配置互斥、容器节点类型与自身 scope 合法性
        for (Node node : nodes) {
            boolean embedded = EmbeddedSubProcessConfig.isDeclared(node);
            if (embedded && StringUtils.isNotEmpty(node.getEventType())) {
                throw fail(node, "event 与 embeddedSubProcess 不能同时配置");
            }
            if (embedded) {
                if (!NodeType.isBetween(node.getNodeType())) {
                    throw fail(node, "内置子流程容器必须是中间节点");
                }
                if (StringUtils.isNotEmpty(node.getScopeNodeCode())
                    && node.getNodeCode().equals(node.getScopeNodeCode())) {
                    throw fail(node, "内置子流程容器不能自包含");
                }
                EmbeddedSubProcessConfig.optional(node);
            }
        }

        // 2. 所属容器必须存在且为内置容器；scope 祖先链不得成环
        for (Node node : nodes) {
            String scope = node.getScopeNodeCode();
            if (StringUtils.isEmpty(scope)) {
                continue;
            }
            Node container = nodeMap.get(scope);
            if (container == null || !EmbeddedSubProcessConfig.isDeclared(container)) {
                throw fail(node, "scope_node_code 指向的容器不存在或不是内置子流程容器: " + scope);
            }
            Set<String> seen = new HashSet<>();
            String cursor = node.getNodeCode();
            while (StringUtils.isNotEmpty(cursor)) {
                if (!seen.add(cursor)) {
                    throw fail(node, "内置子流程作用域存在自包含或祖先环");
                }
                Node current = nodeMap.get(cursor);
                cursor = current == null ? null : current.getScopeNodeCode();
            }
        }

        // 3. 每个作用域唯一 START/END，容器配置的起止节点必须是直接成员且类型匹配
        Map<String, List<Node>> membersByScope = new LinkedHashMap<>();
        for (Node node : nodes) {
            String scope = StringUtils.isEmpty(node.getScopeNodeCode()) ? "" : node.getScopeNodeCode();
            membersByScope.computeIfAbsent(scope, key -> new ArrayList<>()).add(node);
        }
        for (Map.Entry<String, List<Node>> entry : membersByScope.entrySet()) {
            String scopeLabel = entry.getKey().isEmpty() ? "根流程" : entry.getKey();
            List<Node> members = entry.getValue();
            List<Node> starts = members.stream().filter(n -> NodeType.isStart(n.getNodeType())).toList();
            List<Node> ends = members.stream().filter(n -> NodeType.isEnd(n.getNodeType())).toList();
            if (starts.size() != 1) {
                throw new FlowException("[" + scopeLabel + "]内置作用域必须且仅有一个开始节点");
            }
            if (ends.size() != 1) {
                throw new FlowException("[" + scopeLabel + "]内置作用域必须且仅有一个结束节点");
            }
            if (!entry.getKey().isEmpty()) {
                Node container = nodeMap.get(entry.getKey());
                EmbeddedSubProcessConfig config = EmbeddedSubProcessConfig.require(container);
                Node start = nodeMap.get(config.getStartNodeCode());
                Node end = nodeMap.get(config.getEndNodeCode());
                if (start == null || !Objects.equals(entry.getKey(), start.getScopeNodeCode())
                    || !NodeType.isStart(start.getNodeType())) {
                    throw fail(container, "startNodeCode 必须是该容器的直接内部开始节点");
                }
                if (end == null || !Objects.equals(entry.getKey(), end.getScopeNodeCode())
                    || !NodeType.isEnd(end.getNodeType())) {
                    throw fail(container, "endNodeCode 必须是该容器的直接内部结束节点");
                }
            }
        }

        // 4. 跨作用域连线拒绝
        for (Skip skip : skips) {
            Node source = nodeMap.get(skip.getNowNodeCode());
            Node target = nodeMap.get(skip.getNextNodeCode());
            if (source == null || target == null) {
                continue;
            }
            String sourceScope = StringUtils.isEmpty(source.getScopeNodeCode()) ? "" : source.getScopeNodeCode();
            String targetScope = StringUtils.isEmpty(target.getScopeNodeCode()) ? "" : target.getScopeNodeCode();
            if (!sourceScope.equals(targetScope)) {
                throw new FlowException("[" + source.getNodeCode() + "->" + target.getNodeCode()
                    + "]不支持跨子流程作用域连线");
            }
        }

        // 5. 容器边界只允许中断型错误 / 定时事件，且边界与附着节点同属外层作用域
        for (Node node : nodes) {
            if (!EventType.isBoundary(node.getEventType())) {
                continue;
            }
            Node attached = nodeMap.get(node.getAttachedToNodeCode());
            if (attached == null || !EmbeddedSubProcessConfig.isDeclared(attached)) {
                continue;
            }
            if (!Boolean.TRUE.equals(node.getInterrupting())) {
                throw fail(node, "容器边界事件必须是中断型");
            }
            if (!EventType.ERROR_BOUNDARY.getValue().equals(node.getEventType())
                && !EventType.TIMER_BOUNDARY.getValue().equals(node.getEventType())) {
                throw fail(node, "容器边界只允许中断型错误或定时事件");
            }
            if (!Objects.equals(node.getScopeNodeCode(), attached.getScopeNodeCode())) {
                throw fail(node, "容器边界事件必须与容器属于同一外层作用域");
            }
        }

        // 6. 每个作用域从开始节点可达所有非边界成员及结束节点
        Map<String, List<String>> adjacency = new HashMap<>();
        Map<String, Integer> incoming = new HashMap<>();
        for (Skip skip : skips) {
            Node source = nodeMap.get(skip.getNowNodeCode());
            Node target = nodeMap.get(skip.getNextNodeCode());
            if (source == null || target == null) {
                continue;
            }
            adjacency.computeIfAbsent(source.getNodeCode(), key -> new ArrayList<>()).add(target.getNodeCode());
            incoming.merge(target.getNodeCode(), 1, Integer::sum);
        }
        for (Map.Entry<String, List<Node>> entry : membersByScope.entrySet()) {
            if (entry.getKey().isEmpty()) {
                continue;
            }
            List<Node> members = entry.getValue();
            Node start = members.stream().filter(n -> NodeType.isStart(n.getNodeType())).findFirst().orElse(null);
            if (start == null) {
                continue;
            }
            Set<String> reachable = reachableFrom(start.getNodeCode(), adjacency, membersByScope.get(entry.getKey()));
            for (Node member : members) {
                if (EventType.isBoundary(member.getEventType())) {
                    continue;
                }
                if (!reachable.contains(member.getNodeCode())) {
                    throw fail(member, "内置作用域内从开始节点不可达");
                }
            }
        }

        // 7. 每个作用域独立 Tarjan SCC：并行 / 包容汇聚网关不可位于回环 SCC
        for (List<Node> members : membersByScope.values()) {
            validateGatewayCycles(members, adjacency, incoming);
        }
    }

    private static Set<String> reachableFrom(String startCode, Map<String, List<String>> adjacency,
                                             List<Node> members) {
        Set<String> allowed = new HashSet<>();
        for (Node member : members) {
            allowed.add(member.getNodeCode());
        }
        Set<String> visited = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        visited.add(startCode);
        queue.add(startCode);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String next : adjacency.getOrDefault(current, Collections.emptyList())) {
                if (allowed.contains(next) && visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return visited;
    }

    private static void validateGatewayCycles(List<Node> members, Map<String, List<String>> adjacency,
                                              Map<String, Integer> incoming) {
        Map<String, Node> memberMap = new LinkedHashMap<>();
        for (Node member : members) {
            memberMap.put(member.getNodeCode(), member);
        }
        Tarjan tarjan = new Tarjan(adjacency, memberMap.keySet());
        for (List<String> component : tarjan.components()) {
            Set<String> componentSet = new HashSet<>(component);
            boolean cyclic = component.size() > 1
                || adjacency.getOrDefault(component.get(0), Collections.emptyList()).contains(component.get(0));
            if (!cyclic) {
                continue;
            }
            for (String code : component) {
                Node node = memberMap.get(code);
                if (node == null) {
                    continue;
                }
                boolean joinGateway = (NodeType.isGateWayParallel(node.getNodeType())
                    || NodeType.isGateWayInclusive(node.getNodeType()))
                    && incoming.getOrDefault(code, 0) > 1;
                if (joinGateway) {
                    throw fail(node, "并行/包容汇聚网关位于回环强连通分量中，存在并发重入风险，禁止发布");
                }
            }
        }
    }

    private static FlowException fail(Node node, String message) {
        return new FlowException("[" + node.getNodeCode() + "]" + message);
    }

    /**
     * 作用域内 Tarjan 强连通分量。
     */
    private static final class Tarjan {
        private final Map<String, List<String>> adjacency;
        private final Set<String> nodes;
        private final Map<String, Integer> indexMap = new HashMap<>();
        private final Map<String, Integer> lowLink = new HashMap<>();
        private final Deque<String> stack = new ArrayDeque<>();
        private final Set<String> onStack = new HashSet<>();
        private final List<List<String>> components = new ArrayList<>();
        private int index;

        private Tarjan(Map<String, List<String>> adjacency, Set<String> nodes) {
            this.adjacency = adjacency;
            this.nodes = nodes;
        }

        private List<List<String>> components() {
            for (String node : nodes) {
                if (!indexMap.containsKey(node)) {
                    strongConnect(node);
                }
            }
            return components;
        }

        private void strongConnect(String node) {
            indexMap.put(node, index);
            lowLink.put(node, index);
            index++;
            stack.push(node);
            onStack.add(node);
            for (String next : adjacency.getOrDefault(node, Collections.emptyList())) {
                if (!nodes.contains(next)) {
                    continue;
                }
                if (!indexMap.containsKey(next)) {
                    strongConnect(next);
                    lowLink.put(node, Math.min(lowLink.get(node), lowLink.get(next)));
                } else if (onStack.contains(next)) {
                    lowLink.put(node, Math.min(lowLink.get(node), indexMap.get(next)));
                }
            }
            if (Objects.equals(lowLink.get(node), indexMap.get(node))) {
                List<String> component = new ArrayList<>();
                while (true) {
                    String item = stack.pop();
                    onStack.remove(item);
                    component.add(item);
                    if (item.equals(node)) {
                        break;
                    }
                }
                components.add(component);
            }
        }
    }
}
