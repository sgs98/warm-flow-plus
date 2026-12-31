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
package org.dromara.warm.flow.spring.boot.config;

import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.capability.FlowCapability;
import org.dromara.warm.flow.core.capability.FlowCapabilityRegistry;
import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.invoker.FrameInvoker;
import org.dromara.warm.flow.core.spi.TenantHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Starter 子流程能力装配与租户能力校验。
 *
 * @author may
 */
class SubProcessStarterCapabilityTest {

    @AfterEach
    void cleanup() {
        FlowCapabilityRegistry.clear();
        FlowEngine.initTenantHandler();
        FrameInvoker.setBeanFunction(null);
        FlowEngine.setFlowConfig(new WarmFlow());
    }

    @Test
    void registersStorageAndCasWithoutTransactionManager() {
        FlowCapabilityRegistry.clear();
        FlowAutoConfig config = new FlowAutoConfig(emptyFactory());
        WarmFlow flow = new WarmFlow();
        flow.setDataSourceType("mysql");
        FlowEngine.setFlowConfig(flow);
        config.after(flow);
        assertTrue(FlowCapabilityRegistry.has(FlowCapability.SUB_PROCESS_STORAGE_V1));
        assertFalse(FlowCapabilityRegistry.has(FlowCapability.FLOW_MUTATION_TX_V1));
        assertFalse(FlowCapabilityRegistry.has(FlowCapability.SUB_PROCESS_RUNTIME_V1));
    }

    @Test
    void registersMutationTxWhenTransactionManagerExists() throws Exception {
        FlowCapabilityRegistry.clear();
        FlowAutoConfig config = new FlowAutoConfig(emptyFactory());
        PlatformTransactionManager tm = new DataSourceTransactionManager(new UnpooledDataSource(
            "org.h2.Driver", "jdbc:h2:mem:starter_tm;DB_CLOSE_DELAY=-1", "sa", ""));
        setTransactionManager(config, tm);
        WarmFlow flow = new WarmFlow();
        flow.setDataSourceType("mysql");
        FlowEngine.setFlowConfig(flow);
        config.after(flow);
        assertTrue(FlowCapabilityRegistry.has(FlowCapability.FLOW_MUTATION_TX_V1));
        assertTrue(FlowCapabilityRegistry.has(FlowCapability.SUB_PROCESS_RUNTIME_V1));
        assertTrue(FlowCapabilityRegistry.isSubProcessReady());
    }

    @Test
    void unsupportedTenantScopeBlocksOnlySubProcesses() throws Exception {
        FlowCapabilityRegistry.clear();
        FlowAutoConfig config = new FlowAutoConfig(emptyFactory());
        PlatformTransactionManager tm = new DataSourceTransactionManager(new UnpooledDataSource(
            "org.h2.Driver", "jdbc:h2:mem:starter_tenant;DB_CLOSE_DELAY=-1", "sa", ""));
        setTransactionManager(config, tm);
        TenantHandler handler = new TenantHandler() {
            @Override
            public String getTenantId() {
                return "t1";
            }
        };
        FrameInvoker.setBeanFunction(type -> TenantHandler.class.equals(type) ? handler : null);
        FlowEngine.initTenantHandler();
        WarmFlow flow = new WarmFlow();
        flow.setDataSourceType("mysql");
        FlowEngine.setFlowConfig(flow);
        config.after(flow);
        assertFalse(FlowCapabilityRegistry.isSubProcessReady());
        assertThrows(FlowException.class, FlowCapabilityRegistry::requireSubProcessReady);
    }

    private static SqlSessionFactory emptyFactory() {
        return new SqlSessionFactoryBuilder().build(new Configuration());
    }

    @SuppressWarnings("unchecked")
    private static void setTransactionManager(FlowAutoConfig config, PlatformTransactionManager tm) throws Exception {
        ObjectProvider<PlatformTransactionManager> provider = new ObjectProvider<PlatformTransactionManager>() {
            @Override
            public PlatformTransactionManager getObject() {
                return tm;
            }

            @Override
            public PlatformTransactionManager getObject(Object... args) {
                return tm;
            }

            @Override
            public PlatformTransactionManager getIfAvailable() {
                return tm;
            }

            @Override
            public PlatformTransactionManager getIfUnique() {
                return tm;
            }
        };
        Field field = FlowAutoConfig.class.getDeclaredField("transactionManager");
        field.setAccessible(true);
        field.set(config, provider);
    }
}
