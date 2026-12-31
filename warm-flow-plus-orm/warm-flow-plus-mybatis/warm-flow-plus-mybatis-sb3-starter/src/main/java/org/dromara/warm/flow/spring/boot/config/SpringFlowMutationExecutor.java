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

import org.dromara.warm.flow.core.tx.FlowMutationExecutor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 基于 Spring 宿主事务管理器的流程变更事务执行器。
 * <p>
 * 使用 {@code PROPAGATION_REQUIRED} 加入或开启宿主事务；顶层调用遇到数据库死锁 /
 * 序列化冲突时整事务回滚并有界重放。已处于外层宿主事务时不局部重放，直接向外抛出。
 *
 * @author may
 */
public class SpringFlowMutationExecutor implements FlowMutationExecutor {

    private final TransactionTemplate requiredTemplate;

    public SpringFlowMutationExecutor(PlatformTransactionManager transactionManager) {
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.requiredTemplate = new TransactionTemplate(transactionManager);
        this.requiredTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
    }

    @Override
    public <T> T required(Supplier<T> action) {
        Objects.requireNonNull(action, "action must not be null");
        return requiredTemplate.execute(status -> action.get());
    }

    @Override
    public <T> T requiredWithDeadlockRetry(int maxAttempts, Supplier<T> action) {
        Objects.requireNonNull(action, "action must not be null");
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            // 外层宿主事务可能已被数据库标记为不可继续，禁止在污染事务内局部重放
            return required(action);
        }
        int attempts = Math.max(1, maxAttempts);
        RuntimeException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return required(action);
            } catch (RuntimeException e) {
                if (!isRetryableDeadlock(e)) {
                    throw e;
                }
                last = e;
                if (attempt == attempts) {
                    throw e;
                }
            }
        }
        throw last == null ? new IllegalStateException("流程事务执行失败") : last;
    }

    /**
     * 判断异常链中是否包含数据库死锁或序列化冲突。
     */
    static boolean isRetryableDeadlock(Throwable throwable) {
        Throwable current = throwable;
        int depth = 0;
        while (current != null && depth++ < 32) {
            if (current instanceof CannotAcquireLockException
                || current instanceof DeadlockLoserDataAccessException
                || current instanceof PessimisticLockingFailureException) {
                return true;
            }
            if (current instanceof SQLException) {
                SQLException sql = (SQLException) current;
                String state = sql.getSQLState();
                int code = sql.getErrorCode();
                if ("40001".equals(state) || "40P01".equals(state) || code == 1213 || code == 1205) {
                    return true;
                }
                String message = sql.getMessage();
                if (message != null) {
                    String lower = message.toLowerCase(Locale.ROOT);
                    if (lower.contains("deadlock") || lower.contains("lock wait timeout")
                        || lower.contains("serialization failure") || lower.contains("concurrent update")) {
                        return true;
                    }
                }
            }
            current = current.getCause();
        }
        return false;
    }
}
