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
package org.dromara.warm.flow.core.spi;


import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 后台调度线程的受控租户作用域持有者。
 * <p>
 * 定时与子流程后台调度器在跨租户扫描并抢占记录后，通过 {@link #open(String)} 将当前线程绑定到
 * 该记录的 {@code tenantId}（允许为 {@code null} 表示无租户记录），并在 {@code finally} 中精确恢复。
 * ORM 适配层的租户条件拼装优先读取本作用域，未开启作用域时才回退调用 {@link TenantHandler#getTenantId()}。
 *
 * @author may
 */
public final class TenantScopeHolder {

    private static final Object NULL_TENANT_SENTINEL = new Object();

    private static final ThreadLocal<Deque<Object>> SCOPE_STACK = new ThreadLocal<>();

    private TenantScopeHolder() {
    }

    /**
     * 开启一层线程级租户作用域，必须在 {@code try-with-resources} 或 {@code finally} 中关闭。
     *
     * @param tenantId 目标租户 ID（可为 {@code null}）
     * @return 关闭时恢复上一层租户上下文的句柄
     */
    public static AutoCloseable open(String tenantId) {
        Deque<Object> stack = SCOPE_STACK.get();
        if (stack == null) {
            stack = new ArrayDeque<>(4);
            SCOPE_STACK.set(stack);
        }
        Object token = tenantId == null ? NULL_TENANT_SENTINEL : tenantId;
        stack.push(token);
        final boolean[] closed = {false};
        return () -> {
            if (closed[0]) {
                return;
            }
            closed[0] = true;
            Deque<Object> current = SCOPE_STACK.get();
            if (current != null && !current.isEmpty()) {
                current.pop();
                if (current.isEmpty()) {
                    SCOPE_STACK.remove();
                }
            } else {
                SCOPE_STACK.remove();
            }
        };
    }

    /**
     * 当前线程是否处于显式绑定的后台租户作用域中。
     *
     * @return 处于作用域中返回 {@code true}
     */
    public static boolean isScoped() {
        Deque<Object> stack = SCOPE_STACK.get();
        return stack != null && !stack.isEmpty();
    }

    /**
     * 获取当前后台租户作用域绑定的租户 ID；未处于作用域或绑定值为 {@code null} 时返回 {@code null}。
     *
     * @return 绑定的租户 ID
     */
    public static String current() {
        Deque<Object> stack = SCOPE_STACK.get();
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Object head = stack.peek();
        return head == NULL_TENANT_SENTINEL ? null : (String) head;
    }

    /**
     * 解析当前生效的租户 ID：若当前线程已通过 {@link #open(String)} 显式绑定，则优先使用绑定值；
     * 否则回退调用 {@code tenantHandler.getTenantId()}。
     *
     * @param tenantHandler 全局租户处理器，可为 {@code null}
     * @return 当前生效的租户 ID
     */
    public static String resolveEffectiveTenantId(TenantHandler tenantHandler) {
        if (isScoped()) {
            return current();
        }
        return tenantHandler == null ? null : tenantHandler.getTenantId();
    }

    /**
     * 强制清理当前线程的全部租户栈（用于线程池任务收尾兜底与测试清理）。
     */
    public static void clear() {
        SCOPE_STACK.remove();
    }
}
