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
package org.dromara.warm.flow.orm.dao;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.constant.EventCons;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.invoker.FrameInvoker;
import org.dromara.warm.flow.core.utils.page.Page;
import org.dromara.warm.flow.orm.entity.FlowEventWait;
import org.dromara.warm.flow.orm.entity.FlowExecutionScope;
import org.dromara.warm.flow.orm.entity.FlowHisTask;
import org.dromara.warm.flow.orm.entity.FlowTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子流程阶段 1 存储底座 H2 真实 SQL 验证（MyBatis）。
 *
 * @author may
 */
class SubProcessStorageJdbcTest {

    private static final String[] TABLES = {"flow_event_wait", "flow_execution",
        "flow_instance", "flow_task",
        "flow_his_task", "flow_node"};

    private static DataSource dataSource;
    private static SqlSessionFactory factory;
    private static final ThreadLocal<SqlSession> SESSIONS = new ThreadLocal<>();
    private static final ThreadLocal<SqlSession> TX_SESSION = new ThreadLocal<>();

    private static final FlowEventWaitDaoImpl eventDao = new FlowEventWaitDaoImpl();
    private static final FlowExecutionScopeDaoImpl scopeDao = new FlowExecutionScopeDaoImpl();
    private static final FlowInstanceDaoImpl instanceDao = new FlowInstanceDaoImpl();
    private static final FlowTaskDaoImpl taskDao = new FlowTaskDaoImpl();
    private static final FlowHisTaskDaoImpl hisTaskDao = new FlowHisTaskDaoImpl();

    private static SqlSession currentSession() {
        SqlSession tx = TX_SESSION.get();
        if (tx != null) {
            return tx;
        }
        SqlSession session = SESSIONS.get();
        if (session == null) {
            session = factory.openSession(true);
            SESSIONS.set(session);
        }
        return session;
    }

    @BeforeAll
    static void init() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
            "jdbc:h2:mem:flow_subprocess_mybatis;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE flow_event_wait (id bigint primary key, tenant_id varchar(40),"
                + " del_flag char(1) default '0', definition_id bigint, instance_id bigint, execution_id bigint,"
                + " node_code varchar(100), wait_kind varchar(20), event_type varchar(40), event_name varchar(100),"
                + " attached_task_id bigint, trigger_type varchar(40),"
                + " trigger_interval varchar(100), next_trigger_at timestamp, timezone varchar(40),"
                + " repeat_count int, max_repeat_count int, status varchar(40), retry_count int,"
                + " max_retry_count int, retry_at timestamp, lock_owner varchar(64), lock_until timestamp,"
                + " version int, payload varchar(4000), last_error varchar(2000),"
                + " create_time timestamp, update_time timestamp)");
            st.execute("CREATE TABLE flow_execution (id bigint primary key, instance_id bigint not null,"
                + " parent_execution_id bigint, owner_task_id bigint, node_code varchar(100),"
                + " execution_type varchar(20) not null, status varchar(20) not null,"
                + " active_count int not null default 1, version int not null default 0,"
                + " create_time timestamp, update_time timestamp, del_flag char(1) default '0',"
                + " tenant_id varchar(40), CONSTRAINT uk_owner UNIQUE(owner_task_id))");
            st.execute("CREATE TABLE flow_instance (id bigint primary key, business_id varchar(100),"
                + " definition_id bigint, tenant_id varchar(40), node_type int, node_code varchar(100),"
                + " node_name varchar(100), variable varchar(4000), flow_status varchar(40),"
                + " activity_status int, def_json varchar(1000), create_by varchar(64),"
                + " create_time timestamp, update_time timestamp, del_flag char(1) default '0',"
                + " ext varchar(1000), update_by varchar(64))");
            st.execute("CREATE TABLE flow_task (id bigint primary key, node_code varchar(100),"
                + " node_name varchar(100), node_type int, flow_status varchar(40), definition_id bigint,"
                + " instance_id bigint, form_custom char(1), form_path varchar(100), execution_id bigint,"
                + " create_time timestamp, update_time timestamp, del_flag char(1) default '0',"
                + " tenant_id varchar(40), create_by varchar(64), update_by varchar(64))");
            st.execute("CREATE TABLE flow_his_task (id bigint primary key, node_code varchar(100),"
                + " node_name varchar(100), node_type int, target_node_code varchar(100),"
                + " target_node_name varchar(100), approver varchar(64), collaborator varchar(64),"
                + " definition_id bigint, instance_id bigint, task_id bigint, cooperate_type varchar(20),"
                + " skip_type varchar(20), flow_status varchar(40), form_custom char(1),"
                + " form_path varchar(100), message varchar(1000), variable varchar(4000), ext varchar(1000),"
                + " node_config varchar(1000), create_time timestamp, update_time timestamp,"
                + " tenant_id varchar(40), del_flag char(1) default '0', execution_id bigint)");
            st.execute("CREATE TABLE flow_node (id bigint primary key, node_type int, definition_id bigint,"
                + " node_code varchar(100), node_name varchar(100), permission_flag varchar(200),"
                + " node_ratio varchar(200), cooperate_type varchar(20), coordinate varchar(100),"
                + " any_node_skip varchar(100), listener_type varchar(100), listener_path varchar(400),"
                + " form_custom char(1), form_path varchar(100), create_time timestamp, update_time timestamp,"
                + " create_by varchar(64), update_by varchar(64), ext clob, node_config clob,"
                + " event_type varchar(40), event_name varchar(100), attached_to_node_code varchar(100),"
                + " interrupting int, scope_node_code varchar(100), del_flag char(1) default '0',"
                + " tenant_id varchar(40))");
        }
        Configuration configuration = new Configuration();
        configuration.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
        configuration.setEnvironment(new Environment("test", new JdbcTransactionFactory(), dataSource));
        String[] xmls = {"FlowEventWaitMapper.xml", "FlowExecutionScopeMapper.xml", "FlowInstanceMapper.xml",
            "FlowTaskMapper.xml", "FlowHisTaskMapper.xml", "FlowNodeMapper.xml"};
        for (String xml : xmls) {
            String path = "warm/flow/" + xml;
            try (InputStream in = Resources.getResourceAsStream(path)) {
                new XMLMapperBuilder(in, configuration, path, configuration.getSqlFragments()).parse();
            }
        }
        factory = new SqlSessionFactoryBuilder().build(configuration);
        FrameInvoker.setBeanFunction(type -> {
            if (type != null && type.getName().startsWith("org.dromara.warm.flow.orm.mapper.")) {
                return currentSession().getMapper((Class) type);
            }
            return null;
        });
        FlowEngine.setFlowConfig(new WarmFlow());
    }

    @BeforeEach
    void clean() {
        FlowEngine.setFlowConfig(new WarmFlow());
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            for (String table : TABLES) {
                st.execute("DELETE FROM " + table);
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        SqlSession session = SESSIONS.get();
        if (session != null) {
            session.clearCache();
        }
    }

    @AfterEach
    void teardown() {
        TX_SESSION.remove();
        FlowEngine.setFlowConfig(new WarmFlow());
    }

    @Test
    void executionScopePaginationUsesSqlForEachSupportedDialect() {
        String oracle = pageSql("oracle");
        assertTrue(oracle.toUpperCase().contains("ROWNUM"), oracle);
        assertFalse(oracle.toUpperCase().contains("LIMIT"), oracle);

        String sqlServer = pageSql("sqlserver").toUpperCase();
        assertTrue(sqlServer.contains("OFFSET ? ROWS FETCH NEXT ? ROWS ONLY"), sqlServer);
        assertFalse(sqlServer.contains("LIMIT"), sqlServer);

        String mysql = pageSql("mysql").toUpperCase();
        assertTrue(mysql.contains("LIMIT ? OFFSET ?"), mysql);
        String postgresql = pageSql("postgresql").toUpperCase();
        assertTrue(postgresql.contains("LIMIT ? OFFSET ?"), postgresql);
    }

    private String pageSql(String dataSourceType) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("entity", new FlowExecutionScope());
        parameters.put("page", new Page<FlowExecutionScope>(10, 5));
        parameters.put("order", "t.id ASC");
        parameters.put("dataSourceType", dataSourceType);
        return factory.getConfiguration()
            .getMappedStatement("org.dromara.warm.flow.orm.mapper.FlowExecutionScopeMapper.selectList")
            .getBoundSql(parameters).getSql();
    }

    @Test
    void executionScopePaginationReturnsRequestedRows() {
        WarmFlow config = new WarmFlow();
        config.setDataSourceType("mysql");
        FlowEngine.setFlowConfig(config);
        for (long id = 1; id <= 12; id++) {
            scopeDao.save(new FlowExecutionScope().setId(id).setInstanceId(10L)
                .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT).setStatus(FlowCons.EXEC_STATUS_ACTIVE)
                .setActiveCount(1).setVersion(0));
        }

        Page<FlowExecutionScope> page = scopeDao.selectPage(new FlowExecutionScope(),
            new Page<FlowExecutionScope>(2, 5).setOrderBy("t.id").setIsAsc("ASC"));

        assertEquals(12, page.getTotal());
        assertEquals(List.of(6L, 7L, 8L, 9L, 10L), ids(page.getList()));
    }

    @Test
    void scopeActiveCountAndStatusCasHaveSingleWinner() throws Exception {
        scopeDao.save(new FlowExecutionScope().setId(10L).setInstanceId(1L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT).setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1).setVersion(0));

        List<Boolean> countResults = concurrently(2, () -> scopeDao.adjustActiveCount(10L, 0, 1, new Date()));
        assertEquals(1, countResults.stream().filter(Boolean::booleanValue).count());
        FlowExecutionScope afterCount = scopeDao.selectByInstanceId(1L).get(0);
        assertEquals(2, afterCount.getActiveCount());
        assertEquals(1, afterCount.getVersion());

        List<Boolean> statusResults = concurrently(2,
            () -> scopeDao.transitionStatus(10L, FlowCons.EXEC_STATUS_ACTIVE,
                FlowCons.EXEC_STATUS_COMPLETING, 1, new Date()));
        assertEquals(1, statusResults.stream().filter(Boolean::booleanValue).count());
        FlowExecutionScope afterStatus = scopeDao.selectByInstanceId(1L).get(0);
        assertEquals(FlowCons.EXEC_STATUS_COMPLETING, afterStatus.getStatus());
        assertEquals(2, afterStatus.getVersion());
    }

    @Test
    void uniqueNullableColumnsAllowMultipleNullAndRejectDuplicates() {
        scopeDao.save(new FlowExecutionScope().setId(20L).setInstanceId(1L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT).setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1).setVersion(0));
        scopeDao.save(new FlowExecutionScope().setId(21L).setInstanceId(1L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT).setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1).setVersion(0));
        scopeDao.save(new FlowExecutionScope().setId(22L).setInstanceId(1L).setOwnerTaskId(5L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_EMBEDDED).setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1).setVersion(0));
        assertThrows(RuntimeException.class, () -> scopeDao.save(new FlowExecutionScope().setId(23L)
            .setInstanceId(1L).setOwnerTaskId(5L).setExecutionType(FlowCons.EXECUTION_TYPE_EMBEDDED)
            .setStatus(FlowCons.EXEC_STATUS_ACTIVE).setActiveCount(1).setVersion(0)));
    }

    @Test
    void executionScopeQueriesStrictlyIsolateNullAndNumericExecutionIds() {
        taskDao.save(new FlowTask().setId(1L).setInstanceId(100L).setExecutionId(null).setNodeCode("n1"));
        taskDao.save(new FlowTask().setId(2L).setInstanceId(100L).setExecutionId(100L).setNodeCode("n1"));
        taskDao.save(new FlowTask().setId(3L).setInstanceId(100L).setExecutionId(200L).setNodeCode("n1"));
        assertEquals(List.of(1L), ids(taskDao.selectByScope(100L, null, null)));
        assertEquals(List.of(2L), ids(taskDao.selectByScope(100L, 100L, List.of("n1"))));

        hisTaskDao.save(new FlowHisTask().setId(11L).setInstanceId(100L).setExecutionId(null)
            .setNodeCode("n1"));
        hisTaskDao.save(new FlowHisTask().setId(12L).setInstanceId(100L).setExecutionId(100L)
            .setNodeCode("n1"));
        assertEquals(List.of(11L), ids(hisTaskDao.selectByScope(100L, null, null)));
        assertEquals(List.of(12L), ids(hisTaskDao.selectByScope(100L, 100L, null)));

        eventDao.save(new FlowEventWait().setId(21L).setInstanceId(100L).setExecutionId(null)
            .setWaitKind(EventCons.WAIT_KIND_EVENT).setStatus(EventCons.STATUS_WAITING));
        eventDao.save(new FlowEventWait().setId(22L).setInstanceId(100L).setExecutionId(100L)
            .setWaitKind(EventCons.WAIT_KIND_EVENT).setStatus(EventCons.STATUS_WAITING));
        assertEquals(List.of(21L), ids(eventDao.selectByScope(100L, null, EventCons.WAIT_KIND_EVENT)));
        assertEquals(List.of(22L), ids(eventDao.selectByScope(100L, 100L, EventCons.WAIT_KIND_EVENT)));
    }

    @Test
    void logicDeleteModesApplyConsistentlyToNewTables() throws Exception {
        WarmFlow logical = new WarmFlow();
        logical.setLogicDelete(true);
        FlowEngine.setFlowConfig(logical);
        scopeDao.save(new FlowExecutionScope().setId(50L).setInstanceId(5L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT).setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1).setVersion(0));
        assertEquals(1, scopeDao.deleteByInstanceIds(List.of(5L)));
        assertTrue(scopeDao.selectByInstanceId(5L).isEmpty());
        assertEquals("1", rawString("SELECT del_flag FROM flow_execution WHERE id = 50"));

        WarmFlow physical = new WarmFlow();
        physical.setLogicDelete(false);
        FlowEngine.setFlowConfig(physical);
        scopeDao.save(new FlowExecutionScope().setId(51L).setInstanceId(6L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT).setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1).setVersion(0));
        assertEquals(1, scopeDao.deleteByInstanceIds(List.of(6L)));
        assertEquals(0, rawCount("SELECT COUNT(*) FROM flow_execution WHERE id = 51"));
    }


    @Test
    void timerClaimOnlyAcceptsEventWaitKind() {
        Date now = new Date();
        eventDao.save(new FlowEventWait().setId(41L).setInstanceId(200L).setWaitKind(EventCons.WAIT_KIND_EVENT)
            .setStatus(EventCons.STATUS_WAITING).setVersion(0)
            .setNextTriggerAt(new Date(now.getTime() - 1000L)));
        eventDao.save(new FlowEventWait().setId(42L).setInstanceId(200L).setWaitKind("OTHER")
            .setStatus(EventCons.STATUS_WAITING).setVersion(0)
            .setNextTriggerAt(new Date(now.getTime() - 1000L)));

        assertFalse(eventDao.claim(42L, 0, "w", now, new Date(now.getTime() + 60_000L)));
        assertTrue(eventDao.claim(41L, 0, "w", now, new Date(now.getTime() + 60_000L)));
    }


    @Test
    void transitionTerminalClearsActiveCount() {
        scopeDao.save(new FlowExecutionScope().setId(60L).setInstanceId(7L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT).setStatus(FlowCons.EXEC_STATUS_COMPLETING)
            .setActiveCount(2).setVersion(0));
        assertTrue(scopeDao.transitionTerminal(60L, FlowCons.EXEC_STATUS_COMPLETING,
            FlowCons.EXEC_STATUS_COMPLETED, 0, new Date()));
        FlowExecutionScope after = scopeDao.selectByInstanceId(7L).get(0);
        assertEquals(FlowCons.EXEC_STATUS_COMPLETED, after.getStatus());
        assertEquals(0, after.getActiveCount());
    }

    private List<Boolean> concurrently(int threads, Supplier<Boolean> action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    SqlSession session = factory.openSession(true);
                    TX_SESSION.set(session);
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        return action.get();
                    } finally {
                        TX_SESSION.remove();
                        session.close();
                    }
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<Long> ids(List<? extends org.dromara.warm.flow.core.entity.RootEntity> rows) {
        return rows.stream().map(org.dromara.warm.flow.core.entity.RootEntity::getId)
            .collect(Collectors.toList());
    }

    private String rawString(String sql) throws Exception {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private int rawCount(String sql) throws Exception {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
