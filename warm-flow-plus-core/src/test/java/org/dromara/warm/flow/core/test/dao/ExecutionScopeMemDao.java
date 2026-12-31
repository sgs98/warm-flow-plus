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
package org.dromara.warm.flow.core.test.dao;

import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.orm.dao.FlowExecutionScopeDao;

import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 单测内存实现：执行作用域 DAO（模拟 owner_task_id 非空唯一与 active_count / status 乐观锁条件更新）。
 *
 * @author may
 */
public class ExecutionScopeMemDao<T extends ExecutionScope> extends InMemoryDao<T> implements FlowExecutionScopeDao<T> {

    private Runnable beforeEnterReconfiguring;

    public ExecutionScopeMemDao(Supplier<T> factory, List<String> log) {
        super(factory, log);
    }

    @Override
    public synchronized T selectById(java.io.Serializable id) {
        return super.selectById(id);
    }

    @Override
    public synchronized int save(T entity) {
        assertUniqueOwnerTask(entity.getOwnerTaskId(), entity.getId());
        if (entity.getVersion() == null) {
            entity.setVersion(0);
        }
        return super.save(entity);
    }

    @Override
    public synchronized void saveBatch(List<T> list) {
        for (T entity : list) {
            assertUniqueOwnerTask(entity.getOwnerTaskId(), entity.getId());
            if (entity.getVersion() == null) {
                entity.setVersion(0);
            }
        }
        super.saveBatch(list);
    }

    private void assertUniqueOwnerTask(Long ownerTaskId, Long selfId) {
        if (ownerTaskId == null) {
            return;
        }
        for (T row : store.values()) {
            if (Objects.equals(row.getOwnerTaskId(), ownerTaskId) && !Objects.equals(row.getId(), selfId)) {
                throw new IllegalStateException("Duplicate owner_task_id: " + ownerTaskId);
            }
        }
    }

    @Override
    public List<T> selectByInstanceId(Long instanceId) {
        log.add(name() + ".selectByInstanceId[" + instanceId + "]");
        return store.values().stream()
            .filter(e -> Objects.equals(e.getInstanceId(), instanceId))
            .sorted(Comparator.comparing(ExecutionScope::getId))
            .map(this::copyOf)
            .collect(Collectors.toList());
    }

    @Override
    public List<T> selectByParentExecutionId(Long parentExecutionId) {
        log.add(name() + ".selectByParentExecutionId[" + parentExecutionId + "]");
        return store.values().stream()
            .filter(e -> Objects.equals(e.getParentExecutionId(), parentExecutionId))
            .sorted(Comparator.comparing(ExecutionScope::getId))
            .map(this::copyOf)
            .collect(Collectors.toList());
    }

    @Override
    public T selectByOwnerTaskId(Long ownerTaskId) {
        log.add(name() + ".selectByOwnerTaskId[" + ownerTaskId + "]");
        if (ownerTaskId == null) {
            return null;
        }
        return store.values().stream()
            .filter(e -> Objects.equals(e.getOwnerTaskId(), ownerTaskId))
            .findFirst()
            .map(this::copyOf)
            .orElse(null);
    }

    @Override
    public synchronized boolean adjustActiveCount(Long id, Integer expectedVersion, int delta, Date now) {
        log.add(name() + ".adjustActiveCount[id=" + id + ",v=" + expectedVersion + ",delta=" + delta + "]");
        T row = store.get(id);
        if (row == null || !FlowCons.EXEC_STATUS_ACTIVE.equals(row.getStatus())) {
            return false;
        }
        int curVer = row.getVersion() == null ? 0 : row.getVersion();
        int expVer = expectedVersion == null ? 0 : expectedVersion;
        if (curVer != expVer) {
            return false;
        }
        int curCount = row.getActiveCount() == null ? 0 : row.getActiveCount();
        int nextCount = curCount + delta;
        if (nextCount < 0) {
            return false;
        }
        row.setActiveCount(nextCount);
        row.setVersion(curVer + 1);
        row.setUpdateTime(now);
        return true;
    }

    @Override
    public synchronized boolean transitionStatus(Long id, String fromStatus, String toStatus,
                                                 Integer expectedVersion, Date now) {
        log.add(name() + ".transitionStatus[id=" + id + "," + fromStatus + "->" + toStatus + ",v=" + expectedVersion + "]");
        T row = store.get(id);
        if (row == null || !Objects.equals(row.getStatus(), fromStatus)) {
            return false;
        }
        int curVer = row.getVersion() == null ? 0 : row.getVersion();
        int expVer = expectedVersion == null ? 0 : expectedVersion;
        if (curVer != expVer) {
            return false;
        }
        row.setStatus(toStatus);
        row.setVersion(curVer + 1);
        row.setUpdateTime(now);
        return true;
    }

    @Override
    public synchronized boolean transitionTerminal(Long id, String fromStatus, String toStatus,
                                                   Integer expectedVersion, Date now) {
        log.add(name() + ".transitionTerminal[id=" + id + "," + fromStatus + "->" + toStatus + ",v=" + expectedVersion + "]");
        T row = store.get(id);
        if (row == null || !Objects.equals(row.getStatus(), fromStatus)) {
            return false;
        }
        int curVer = row.getVersion() == null ? 0 : row.getVersion();
        int expVer = expectedVersion == null ? 0 : expectedVersion;
        if (curVer != expVer) {
            return false;
        }
        row.setStatus(toStatus);
        row.setActiveCount(0);
        row.setVersion(curVer + 1);
        row.setUpdateTime(now);
        return true;
    }

    public synchronized void beforeEnterReconfiguring(Runnable action) {
        beforeEnterReconfiguring = action;
    }

    @Override
    public synchronized boolean enterReconfiguring(Long id, Integer expectedVersion, Date now) {
        Runnable action = beforeEnterReconfiguring;
        beforeEnterReconfiguring = null;
        if (action != null) {
            action.run();
        }
        return transitionStatus(id, FlowCons.EXEC_STATUS_ACTIVE, FlowCons.EXEC_STATUS_RECONFIGURING, expectedVersion, now);
    }

    @Override
    public synchronized boolean exitReconfiguring(Long id, Integer expectedVersion, int newActiveCount, Date now) {
        log.add(name() + ".exitReconfiguring[id=" + id + ",v=" + expectedVersion + ",count=" + newActiveCount + "]");
        if (newActiveCount < 0) {
            return false;
        }
        T row = store.get(id);
        if (row == null || !FlowCons.EXEC_STATUS_RECONFIGURING.equals(row.getStatus())) {
            return false;
        }
        int curVer = row.getVersion() == null ? 0 : row.getVersion();
        int expVer = expectedVersion == null ? 0 : expectedVersion;
        if (curVer != expVer) {
            return false;
        }
        row.setStatus(FlowCons.EXEC_STATUS_ACTIVE);
        row.setActiveCount(newActiveCount);
        row.setVersion(curVer + 1);
        row.setUpdateTime(now);
        return true;
    }

    @Override
    public int deleteByInstanceIds(List<Long> instanceIds) {
        log.add(name() + ".deleteByInstanceIds" + instanceIds);
        List<Long> keys = store.values().stream()
            .filter(e -> instanceIds.contains(e.getInstanceId()))
            .map(ExecutionScope::getId)
            .collect(Collectors.toList());
        keys.forEach(store::remove);
        return keys.size();
    }
}
