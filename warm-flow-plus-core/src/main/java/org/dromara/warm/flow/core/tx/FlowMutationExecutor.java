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
package org.dromara.warm.flow.core.tx;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 框架无关的统一流程变更事务接缝。
 * <p>
 * {@code warm-flow-plus-core} 不直接依赖 Spring 事务管理器；各 starter 在存在
 * {@code PlatformTransactionManager} 时注入具备 {@code PROPAGATION_REQUIRED} 语义与
 * 数据库死锁整事务有界重试的实现，并注册 {@code FLOW_MUTATION_TX_V1} 能力。
 * 未注入时默认退化为直通执行，仅服务于不含子流程的旧流程兼容路径。
 *
 * @author may
 */
@FunctionalInterface
public interface FlowMutationExecutor {

    /**
     * 无事务管理器的默认直通实现（不注册 {@code FLOW_MUTATION_TX_V1}）。
     */
    int DEFAULT_MAX_ATTEMPTS = 3;

    FlowMutationExecutor DIRECT = new FlowMutationExecutor() {
        @Override
        public <T> T required(Supplier<T> action) {
            Objects.requireNonNull(action, "action must not be null");
            return action.get();
        }
    };

    /**
     * 在宿主 {@code REQUIRED} 事务边界内执行动作；嵌套调用加入当前活跃事务。
     *
     * @param action 变更逻辑
     * @param <T>    返回值类型
     * @return 执行结果
     */
    <T> T required(Supplier<T> action);

    /**
     * 在宿主事务边界内执行动作，并在当前调用开启顶层新事务且遭遇数据库死锁 / 序列化冲突时，
     * 按上限做整事务回滚与重放。若调用方已处于外层宿主事务中，实现不得在已污染的外层事务内局部重放，
     * 应直接向上抛出异常交由外层回滚。
     *
     * @param maxAttempts 最大尝试次数（小于 1 时按 1 次处理）
     * @param action      变更逻辑（每次重试必须重新读取数据库最新状态与版本号）
     * @param <T>         返回值类型
     * @return 执行结果
     */
    default <T> T requiredWithDeadlockRetry(int maxAttempts, Supplier<T> action) {
        return required(action);
    }
}
