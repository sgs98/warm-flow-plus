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

/**
 * 流程引擎可选存储与运行时能力标识。
 * <p>
 * 公共实体与 DAO 接口通过 {@code default} 方法保持第三方实现向后兼容，
 * 但 {@code default} 方法不能证明适配器真正持久化了子流程字段或具备宿主事务。
 * 正式 ORM / starter 适配层在初始化时显式注册已满足的能力，发布与启动子流程前统一校验。
 *
 * @author may
 */
public enum FlowCapability {

    /**
     * 子流程存储底座 V1：
     * 包含 {@code flow_execution}、内置子流程作用域字段与实体新增列映射、仅非空值唯一索引。
     */
    SUB_PROCESS_STORAGE_V1,

    /**
     * 统一流程变更事务接缝 V1：
     * 所有会改变 {@code flow_execution} 与 {@code active_count} 的公开入口
     * 均通过宿主事务接缝（{@code REQUIRED} 语义 + 死锁整事务有界重试）执行。
     */
    FLOW_MUTATION_TX_V1,

    /**
     * 子流程运行时 V1：
     * 存在可处理执行作用域边界 / 内部事件的事务型事件处理器，禁止回退到无事务事件处理器。
     */
    SUB_PROCESS_RUNTIME_V1
}
