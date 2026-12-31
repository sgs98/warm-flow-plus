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

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.utils.StringUtils;

import java.util.Map;

/**
 * 内置子流程容器配置（{@code node_config.embeddedSubProcess}）。
 *
 * @author may
 */
public final class EmbeddedSubProcessConfig {

    /**
     * node_config 中的配置键。
     */
    public static final String CONFIG_KEY = "embeddedSubProcess";

    private final String startNodeCode;
    private final String endNodeCode;

    private EmbeddedSubProcessConfig(String startNodeCode, String endNodeCode) {
        this.startNodeCode = startNodeCode;
        this.endNodeCode = endNodeCode;
    }

    public String getStartNodeCode() {
        return startNodeCode;
    }

    public String getEndNodeCode() {
        return endNodeCode;
    }

    /**
     * 判断节点配置中是否声明了 embeddedSubProcess 键（即使字段不完整也视为容器声明，交由校验拒绝）。
     *
     * @param node 节点
     * @return 配置中是否包含 embeddedSubProcess
     */
    public static boolean isDeclared(Node node) {
        Map<String, Object> root = rawRoot(node);
        return root != null && root.containsKey(CONFIG_KEY);
    }

    /**
     * 判断节点是否为已声明且字段完整可解析的内置子流程容器。
     *
     * @param node 节点
     * @return 是否为内置子流程容器
     */
    public static boolean isContainer(Node node) {
        return optional(node) != null;
    }

    /**
     * 解析节点上的内置子流程配置；未声明时返回 {@code null}，声明非法时抛 {@link FlowException}。
     *
     * @param node 节点
     * @return 配置；未声明返回 {@code null}
     */
    public static EmbeddedSubProcessConfig optional(Node node) {
        if (node == null) {
            return null;
        }
        Map<String, Object> root = rawRoot(node);
        if (root == null || !root.containsKey(CONFIG_KEY)) {
            return null;
        }
        Object value = root.get(CONFIG_KEY);
        if (!(value instanceof Map<?, ?> map)) {
            throw invalid(node, "embeddedSubProcess 必须为对象");
        }
        String start = text(map.get("startNodeCode"));
        String end = text(map.get("endNodeCode"));
        if (StringUtils.isEmpty(start) || StringUtils.isEmpty(end)) {
            throw invalid(node, "embeddedSubProcess 必须同时配置 startNodeCode 与 endNodeCode");
        }
        return new EmbeddedSubProcessConfig(start, end);
    }

    /**
     * 解析内置子流程配置，未配置时抛 {@link FlowException}。
     *
     * @param node 节点
     * @return 配置
     */
    public static EmbeddedSubProcessConfig require(Node node) {
        EmbeddedSubProcessConfig config = optional(node);
        if (config == null) {
            throw invalid(node, "未配置内置子流程");
        }
        return config;
    }

    /**
     * 解析完整 node_config JSON 为 Map；无配置或解析失败时返回 {@code null}。
     */
    private static Map<String, Object> rawRoot(Node node) {
        String json = node.getNodeConfig();
        if (StringUtils.isEmpty(json) || FlowEngine.jsonConvert == null) {
            return null;
        }
        try {
            return FlowEngine.jsonConvert.strToMap(json);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String text(Object value) {
        return value instanceof String ? ((String) value).trim() : null;
    }

    private static FlowException invalid(Node node, String message) {
        return new FlowException("[" + node.getNodeCode() + "]" + message);
    }
}
