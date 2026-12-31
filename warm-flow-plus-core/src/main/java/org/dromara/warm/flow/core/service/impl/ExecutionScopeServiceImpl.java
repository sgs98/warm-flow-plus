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
package org.dromara.warm.flow.core.service.impl;

import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.orm.dao.FlowExecutionScopeDao;
import org.dromara.warm.flow.core.orm.service.impl.WarmServiceImpl;
import org.dromara.warm.flow.core.service.ExecutionScopeService;
import org.dromara.warm.flow.core.utils.CollUtil;
import org.dromara.warm.flow.core.utils.SqlHelper;

import java.util.Collections;
import java.util.Date;
import java.util.List;

/**
 * 流程执行作用域服务实现。
 *
 * @author may
 */
public class ExecutionScopeServiceImpl extends WarmServiceImpl<FlowExecutionScopeDao<ExecutionScope>, ExecutionScope>
    implements ExecutionScopeService {

    @Override
    public ExecutionScopeService setDao(FlowExecutionScopeDao<ExecutionScope> warmDao) {
        this.warmDao = warmDao;
        return this;
    }

    @Override
    public List<ExecutionScope> listByInstanceId(Long instanceId) {
        if (instanceId == null) {
            return Collections.emptyList();
        }
        return getDao().selectByInstanceId(instanceId);
    }

    @Override
    public List<ExecutionScope> listByParentExecutionId(Long parentExecutionId) {
        if (parentExecutionId == null) {
            return Collections.emptyList();
        }
        return getDao().selectByParentExecutionId(parentExecutionId);
    }

    @Override
    public ExecutionScope getByOwnerTaskId(Long ownerTaskId) {
        if (ownerTaskId == null) {
            return null;
        }
        return getDao().selectByOwnerTaskId(ownerTaskId);
    }

    @Override
    public boolean adjustActiveCount(Long id, Integer expectedVersion, int delta, Date now) {
        if (id == null || expectedVersion == null) {
            return false;
        }
        return getDao().adjustActiveCount(id, expectedVersion, delta, now == null ? new Date() : now);
    }

    @Override
    public boolean transitionStatus(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now) {
        if (id == null || expectedVersion == null || fromStatus == null || toStatus == null) {
            return false;
        }
        return getDao().transitionStatus(id, fromStatus, toStatus, expectedVersion, now == null ? new Date() : now);
    }

    @Override
    public boolean transitionTerminal(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now) {
        if (id == null || expectedVersion == null || fromStatus == null || toStatus == null) {
            return false;
        }
        return getDao().transitionTerminal(id, fromStatus, toStatus, expectedVersion,
            now == null ? new Date() : now);
    }

    @Override
    public boolean enterReconfiguring(Long id, Integer expectedVersion, Date now) {
        if (id == null || expectedVersion == null) {
            return false;
        }
        return getDao().enterReconfiguring(id, expectedVersion, now == null ? new Date() : now);
    }

    @Override
    public boolean exitReconfiguring(Long id, Integer expectedVersion, int newActiveCount, Date now) {
        if (id == null || expectedVersion == null || newActiveCount < 0) {
            return false;
        }
        return getDao().exitReconfiguring(id, expectedVersion, newActiveCount, now == null ? new Date() : now);
    }

    @Override
    public boolean deleteByInstanceIds(List<Long> instanceIds) {
        if (CollUtil.isEmpty(instanceIds)) {
            return false;
        }
        return SqlHelper.retBool(getDao().deleteByInstanceIds(instanceIds));
    }
}
