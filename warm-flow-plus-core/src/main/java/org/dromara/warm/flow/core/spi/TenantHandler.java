/*
 *    Copyright 2024-2025, Warm-Flow (290631660@qq.com).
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
package org.dromara.warm.flow.core.spi;

/**
 * 全局租户处理器接口。
 * <p>
 * ORM 适配层可通过该扩展点获取当前租户 ID，并把租户条件写入查询、保存或逻辑删除操作。
 *
 * @author warm
 */
public interface TenantHandler {

    /**
     * 获取当前租户 ID。
     *
     * @return 租户 ID
     */
    String getTenantId();

    /**
     * 是否支持后台调度线程显式切换单租户执行上下文。
     * <p>
     * 当多租户宿主使用子流程时，
     * 后台调度器跨租户扫描到等待记录后必须切入对应租户上下文再执行 DAO 与监听器；
     * 若宿主依赖外部线程上下文（如 MyBatis-Plus {@code TenantLineInnerInterceptor} 读取自定义 ThreadLocal），
     * 必须覆盖本方法返回 {@code true} 并实现 {@link #withTenant(String)}。
     *
     * @return 支持后台切换返回 {@code true}，默认 {@code false}
     */
    default boolean supportsTenantScope() {
        return false;
    }

    /**
     * 将当前线程切换到指定租户上下文，返回在 {@code finally} 中恢复原上下文的句柄。
     * <p>
     * 实现方应同时调用 {@link TenantScopeHolder#open(String)}（或在其自身 ThreadLocal 切换后一并恢复），
     * 确保引擎内置租户填充与外部 ORM 租户拦截器看到同一个 {@code tenantId}。
     *
     * @param tenantId 目标租户 ID
     * @return 用于恢复原上下文的 {@link AutoCloseable}
     */
    default AutoCloseable withTenant(String tenantId) {
        throw new UnsupportedOperationException("当前 TenantHandler 未实现后台租户上下文切换（withTenant）");
    }

}
