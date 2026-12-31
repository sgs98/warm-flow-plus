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

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.invoker.FrameInvoker;
import org.dromara.warm.flow.core.orm.dao.FlowExecutionScopeDao;
import org.dromara.warm.flow.core.utils.StringUtils;
import org.dromara.warm.flow.orm.entity.FlowExecutionScope;
import org.dromara.warm.flow.orm.mapper.FlowExecutionScopeMapper;
import org.dromara.warm.flow.orm.utils.TenantDeleteUtil;

import java.util.Date;
import java.util.List;

/**
 * 流程执行作用域 DAO 实现（MyBatis）。
 *
 * @author may
 */
public class FlowExecutionScopeDaoImpl extends WarmDaoImpl<FlowExecutionScope>
    implements FlowExecutionScopeDao<FlowExecutionScope> {

    @Override
    public FlowExecutionScopeMapper getMapper() {
        return FrameInvoker.getBean(FlowExecutionScopeMapper.class);
    }

    @Override
    public FlowExecutionScope newEntity() {
        return new FlowExecutionScope();
    }

    @Override
    public List<FlowExecutionScope> selectByInstanceId(Long instanceId) {
        return getMapper().selectByInstanceId(instanceId, TenantDeleteUtil.getEntity(newEntity()));
    }

    @Override
    public List<FlowExecutionScope> selectByParentExecutionId(Long parentExecutionId) {
        return getMapper().selectByParentExecutionId(parentExecutionId, TenantDeleteUtil.getEntity(newEntity()));
    }

    @Override
    public FlowExecutionScope selectByOwnerTaskId(Long ownerTaskId) {
        return getMapper().selectByOwnerTaskId(ownerTaskId, TenantDeleteUtil.getEntity(newEntity()));
    }

    @Override
    public boolean adjustActiveCount(Long id, Integer expectedVersion, int delta, Date now) {
        return getMapper().adjustActiveCount(id, expectedVersion, delta, now,
            TenantDeleteUtil.getEntity(newEntity())) == 1;
    }

    @Override
    public boolean transitionStatus(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now) {
        return getMapper().transitionStatus(id, fromStatus, toStatus, expectedVersion, now,
            TenantDeleteUtil.getEntity(newEntity())) == 1;
    }

    @Override
    public boolean transitionTerminal(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now) {
        return getMapper().transitionTerminal(id, fromStatus, toStatus, expectedVersion, now,
            TenantDeleteUtil.getEntity(newEntity())) == 1;
    }

    @Override
    public boolean enterReconfiguring(Long id, Integer expectedVersion, Date now) {
        return transitionStatus(id, FlowCons.EXEC_STATUS_ACTIVE, FlowCons.EXEC_STATUS_RECONFIGURING,
            expectedVersion, now);
    }

    @Override
    public boolean exitReconfiguring(Long id, Integer expectedVersion, int newActiveCount, Date now) {
        if (newActiveCount < 0) {
            return false;
        }
        return getMapper().exitReconfiguring(id, expectedVersion, newActiveCount, now,
            TenantDeleteUtil.getEntity(newEntity())) == 1;
    }

    @Override
    public int deleteByInstanceIds(List<Long> instanceIds) {
        FlowExecutionScope entity = TenantDeleteUtil.getEntity(newEntity());
        if (StringUtils.isNotEmpty(entity.getDelFlag())) {
            return getMapper().updateByInstanceIdsLogic(instanceIds, entity,
                FlowEngine.getFlowConfig().getLogicDeleteValue(), entity.getDelFlag());
        }
        return getMapper().deleteByInstanceIds(instanceIds, entity);
    }
}
