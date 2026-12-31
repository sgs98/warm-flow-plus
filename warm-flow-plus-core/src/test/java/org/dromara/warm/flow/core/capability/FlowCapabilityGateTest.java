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

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.invoker.FrameInvoker;
import org.dromara.warm.flow.core.service.InsService;
import org.dromara.warm.flow.core.spi.PermissionHandler;
import org.dromara.warm.flow.core.spi.TenantHandler;
import org.dromara.warm.flow.core.spi.TenantScopeHolder;
import org.dromara.warm.flow.core.test.entity.TestInstance;
import org.dromara.warm.flow.core.tx.FlowMutationExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 子流程能力门控、事务接缝与多租户作用域切换测试。
 *
 * @author may
 */
class FlowCapabilityGateTest {

    private WarmFlow previousConfig;

    @BeforeEach
    void setUp() {
        previousConfig = FlowEngine.getFlowConfig();
        FlowCapabilityRegistry.clear();
        TenantScopeHolder.clear();
        FlowEngine.setMutationExecutor(null);
    }

    @AfterEach
    void tearDown() {
        FlowCapabilityRegistry.clear();
        TenantScopeHolder.clear();
        FlowEngine.setMutationExecutor(null);
        FlowEngine.setFlowConfig(previousConfig);
    }

    @Test
    void defaultConfigurationStillRequiresAdapterCapabilities() {
        FlowEngine.setFlowConfig(new WarmFlow());
        assertFalse(FlowCapabilityRegistry.isSubProcessReady());
        FlowException ex = assertThrows(FlowException.class, FlowCapabilityRegistry::requireSubProcessReady);
        assertTrue(ex.getMessage().contains(FlowCapability.SUB_PROCESS_STORAGE_V1.name()));
    }

    @Test
    void requireSubProcessReadyReportsMissingCapabilities() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);

        FlowCapabilityRegistry.register(FlowCapability.SUB_PROCESS_STORAGE_V1);

        FlowException ex = assertThrows(FlowException.class, FlowCapabilityRegistry::requireSubProcessReady);
        assertTrue(ex.getMessage().contains(FlowCapability.FLOW_MUTATION_TX_V1.name()));
    }

    @Test
    void requireSubProcessReadySucceedsWhenAllCapabilitiesRegistered() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);

        FlowCapabilityRegistry.registerAll(
            FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1,
            FlowCapability.SUB_PROCESS_RUNTIME_V1
        );

        assertDoesNotThrow(FlowCapabilityRegistry::requireSubProcessReady);
        assertTrue(FlowCapabilityRegistry.isSubProcessReady());
    }

    @Test
    void tenantScopeHolderRestoresNestedScopesEvenOnException() {
        assertNull(TenantScopeHolder.current());
        assertFalse(TenantScopeHolder.isScoped());

        try (AutoCloseable outer = TenantScopeHolder.open("tenant-a")) {
            assertEquals("tenant-a", TenantScopeHolder.current());
            assertTrue(TenantScopeHolder.isScoped());
            assertEquals("tenant-a", TenantScopeHolder.resolveEffectiveTenantId(() -> "web-tenant"));

            assertThrows(IllegalStateException.class, () -> {
                try (AutoCloseable inner = TenantScopeHolder.open("tenant-b")) {
                    assertEquals("tenant-b", TenantScopeHolder.current());
                    throw new IllegalStateException("boom");
                }
            });

            assertEquals("tenant-a", TenantScopeHolder.current());
        } catch (Exception e) {
            fail(e);
        }

        assertNull(TenantScopeHolder.current());
        assertFalse(TenantScopeHolder.isScoped());
        assertEquals("web-tenant", TenantScopeHolder.resolveEffectiveTenantId(() -> "web-tenant"));
    }

    @Test
    void tenantHandlerDefaultDoesNotSupportScopeAndCustomScopeDelegates() throws Exception {
        TenantHandler legacyHandler = () -> "t-legacy";
        assertFalse(legacyHandler.supportsTenantScope());
        assertThrows(UnsupportedOperationException.class, () -> legacyHandler.withTenant("t-1"));

        AtomicBoolean closed = new AtomicBoolean(false);
        TenantHandler scopedHandler = new TenantHandler() {
            @Override
            public String getTenantId() {
                return TenantScopeHolder.isScoped() ? TenantScopeHolder.current() : "t-req";
            }

            @Override
            public boolean supportsTenantScope() {
                return true;
            }

            @Override
            public AutoCloseable withTenant(String tenantId) {
                AutoCloseable holderClose = TenantScopeHolder.open(tenantId);
                return () -> {
                    holderClose.close();
                    closed.set(true);
                };
            }
        };

        assertEquals("t-req", scopedHandler.getTenantId());
        try (AutoCloseable ignored = scopedHandler.withTenant("t-job")) {
            assertEquals("t-job", scopedHandler.getTenantId());
        }
        assertTrue(closed.get());
        assertEquals("t-req", scopedHandler.getTenantId());
    }

    @Test
    void flowMutationExecutorDelegatesThroughFlowEngine() {
        // 默认未注入时直接执行动作（供不含子流程的旧路径兼容）
        assertEquals("direct", FlowEngine.mutationExecutor().required(() -> "direct"));

        AtomicInteger calls = new AtomicInteger();
        FlowMutationExecutor custom = new FlowMutationExecutor() {
            @Override
            public <T> T required(java.util.function.Supplier<T> action) {
                calls.incrementAndGet();
                return action.get();
            }
        };
        FlowEngine.setMutationExecutor(custom);
        assertEquals(42, FlowEngine.mutationExecutor().requiredWithDeadlockRetry(3, () -> 42));
        assertEquals(1, calls.get());
    }

    @Test
    void permissionHandlerDefaultInstanceActionPermissionChecksCreator() {
        Instance instance = new TestInstance().setId(100L).setCreateBy("alice");
        InsService stubInsService = (InsService) java.lang.reflect.Proxy.newProxyInstance(
            InsService.class.getClassLoader(),
            new Class<?>[]{InsService.class},
            (proxy, method, args) -> {
                if ("getById".equals(method.getName()) && Long.valueOf(100L).equals(args[0])) {
                    return instance;
                }
                return null;
            }
        );
        FrameInvoker.setBeanFunction(clazz -> InsService.class.equals(clazz) ? stubInsService : null);

        PermissionHandler handler = new PermissionHandler() {
            @Override
            public List<String> permissions() {
                return Collections.emptyList();
            }

            @Override
            public String getHandler() {
                return "alice";
            }
        };

        assertTrue(handler.hasInstanceActionPermission(100L, "TERMINATE", "alice"));
        assertFalse(handler.hasInstanceActionPermission(100L, "TERMINATE", "bob"));
        assertFalse(handler.hasInstanceActionPermission(100L, "TERMINATE", ""));
        assertFalse(handler.hasInstanceActionPermission(999L, "TERMINATE", "alice"));
    }
}
