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
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 统一流程变更事务执行器：顶层死锁整事务回滚重放，外层事务内不局部重放。
 *
 * @author may
 */
class SpringFlowMutationExecutorTest {

    @Test
    void topLevelDeadlockRetryRollsBackWholeTransaction() {
        UnpooledDataSource ds = dataSource();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE flow_probe (id int primary key, val varchar(20))");
        SpringFlowMutationExecutor executor =
            new SpringFlowMutationExecutor(new DataSourceTransactionManager(ds));
        AtomicInteger attempts = new AtomicInteger();
        String result = executor.requiredWithDeadlockRetry(3, () -> {
            int attempt = attempts.incrementAndGet();
            jdbc.update("INSERT INTO flow_probe(id, val) VALUES (1, ?)", "a" + attempt);
            if (attempt == 1) {
                throw new CannotAcquireLockException("simulated deadlock");
            }
            return "ok";
        });
        assertEquals("ok", result);
        assertEquals(2, attempts.get());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM flow_probe", Integer.class));
    }

    @Test
    void outerTransactionIsNotReplayedLocally() {
        UnpooledDataSource ds = dataSource();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE flow_probe (id int primary key, val varchar(20))");
        DataSourceTransactionManager tm = new DataSourceTransactionManager(ds);
        SpringFlowMutationExecutor executor = new SpringFlowMutationExecutor(tm);
        TransactionTemplate outer = new TransactionTemplate(tm);
        AtomicInteger attempts = new AtomicInteger();
        assertThrows(CannotAcquireLockException.class, () -> outer.execute(status -> {
            jdbc.update("INSERT INTO flow_probe(id, val) VALUES (1, 'outer')");
            return executor.requiredWithDeadlockRetry(5, () -> {
                attempts.incrementAndGet();
                throw new CannotAcquireLockException("simulated deadlock");
            });
        }));
        assertEquals(1, attempts.get());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM flow_probe", Integer.class));
    }

    private static UnpooledDataSource dataSource() {
        return new UnpooledDataSource("org.h2.Driver",
            "jdbc:h2:mem:tx_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
    }
}
