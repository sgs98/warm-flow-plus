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
package org.dromara.warm.flow.core.capability;

import org.dromara.warm.flow.core.exception.FlowException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 引擎能力注册表与子流程门禁检查器。
 *
 * @author may
 */
public final class FlowCapabilityRegistry {

    private static final List<FlowCapability> REQUIRED_SUB_PROCESS_CAPABILITIES = List.of(
        FlowCapability.SUB_PROCESS_STORAGE_V1,
        FlowCapability.FLOW_MUTATION_TX_V1,
        FlowCapability.SUB_PROCESS_RUNTIME_V1
    );

    private static final Set<FlowCapability> REGISTERED =
        Collections.synchronizedSet(EnumSet.noneOf(FlowCapability.class));

    private FlowCapabilityRegistry() {
    }

    /**
     * 注册单个能力。
     *
     * @param capability 能力枚举
     */
    public static void register(FlowCapability capability) {
        if (capability != null) {
            REGISTERED.add(capability);
        }
    }

    /**
     * 批量注册能力。
     *
     * @param capabilities 能力集合
     */
    public static void registerAll(FlowCapability... capabilities) {
        if (capabilities == null) {
            return;
        }
        for (FlowCapability capability : capabilities) {
            register(capability);
        }
    }

    /**
     * 撤销单个能力注册。
     *
     * @param capability 能力枚举
     */
    public static void unregister(FlowCapability capability) {
        if (capability != null) {
            REGISTERED.remove(capability);
        }
    }

    /**
     * 清空已注册能力（供引擎重置与测试隔离使用）。
     */
    public static void clear() {
        REGISTERED.clear();
    }

    /**
     * 判断指定能力是否已注册。
     *
     * @param capability 能力枚举
     * @return 已注册返回 {@code true}
     */
    public static boolean has(FlowCapability capability) {
        return capability != null && REGISTERED.contains(capability);
    }

    /**
     * 获取当前已注册能力的只读快照。
     *
     * @return 已注册能力集合
     */
    public static Set<FlowCapability> snapshot() {
        synchronized (REGISTERED) {
            return REGISTERED.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(EnumSet.copyOf(REGISTERED));
        }
    }

    /**
     * 子流程默认可用，实际就绪状态由宿主注册的能力决定。
     *
     * @return 就绪返回 {@code true}
     */
    public static boolean isSubProcessReady() {
        return REGISTERED.containsAll(REQUIRED_SUB_PROCESS_CAPABILITIES);
    }

    /**
     * 校验子流程所需的存储、事务与运行时能力；不满足时抛出包含具体缺失项的 {@link FlowException}。
     */
    public static void requireSubProcessReady() {
        List<String> missing = new ArrayList<>();
        for (FlowCapability required : REQUIRED_SUB_PROCESS_CAPABILITIES) {
            if (!has(required)) {
                missing.add(required.name());
            }
        }
        if (!missing.isEmpty()) {
            throw new FlowException("当前 ORM/运行时适配不支持子流程，缺失能力：" + String.join(", ", missing)
                + "。请检查存储适配、宿主事务管理器及多租户环境的 TenantHandler.supportsTenantScope/withTenant");
        }
    }
}
