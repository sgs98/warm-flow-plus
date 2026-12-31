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

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.invoker.FrameInvoker;
import org.dromara.warm.flow.core.orm.dao.FlowExecutionScopeDao;
import org.dromara.warm.flow.orm.entity.FlowExecutionScope;
import org.dromara.warm.flow.orm.mapper.FlowExecutionScopeMapper;

import java.util.Date;
import java.util.List;

/**
 * 流程执行作用域 DAO 实现（MyBatis-Plus）。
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
        LambdaQueryWrapper<FlowExecutionScope> wrapper = new LambdaQueryWrapper<FlowExecutionScope>()
            .eq(FlowExecutionScope::getInstanceId, instanceId)
            .orderByAsc(FlowExecutionScope::getCreateTime)
            .orderByAsc(FlowExecutionScope::getId);
        lockRead(wrapper);
        return getMapper().selectList(wrapper);
    }

    @Override
    public List<FlowExecutionScope> selectByParentExecutionId(Long parentExecutionId) {
        LambdaQueryWrapper<FlowExecutionScope> wrapper = new LambdaQueryWrapper<FlowExecutionScope>()
            .eq(FlowExecutionScope::getParentExecutionId, parentExecutionId)
            .orderByAsc(FlowExecutionScope::getCreateTime)
            .orderByAsc(FlowExecutionScope::getId);
        lockRead(wrapper);
        return getMapper().selectList(wrapper);
    }

    @Override
    public FlowExecutionScope selectByOwnerTaskId(Long ownerTaskId) {
        if (ownerTaskId == null) {
            return null;
        }
        LambdaQueryWrapper<FlowExecutionScope> wrapper = new LambdaQueryWrapper<FlowExecutionScope>()
            .eq(FlowExecutionScope::getOwnerTaskId, ownerTaskId);
        lockRead(wrapper);
        List<FlowExecutionScope> rows = getMapper().selectList(wrapper);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Override
    public boolean adjustActiveCount(Long id, Integer expectedVersion, int delta, Date now) {
        LambdaUpdateWrapper<FlowExecutionScope> wrapper = new LambdaUpdateWrapper<FlowExecutionScope>()
            .eq(FlowExecutionScope::getId, id)
            .eq(FlowExecutionScope::getStatus, FlowCons.EXEC_STATUS_ACTIVE)
            .eq(FlowExecutionScope::getVersion, expectedVersion)
            .apply("active_count + {0} >= 0", delta)
            .setSql("active_count = active_count + (" + delta + ")")
            .setSql("version = version + 1")
            .set(FlowExecutionScope::getUpdateTime, now);
        return getMapper().update(null, wrapper) == 1;
    }

    @Override
    public boolean transitionStatus(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now) {
        LambdaUpdateWrapper<FlowExecutionScope> wrapper = new LambdaUpdateWrapper<FlowExecutionScope>()
            .eq(FlowExecutionScope::getId, id)
            .eq(FlowExecutionScope::getStatus, fromStatus)
            .eq(FlowExecutionScope::getVersion, expectedVersion)
            .set(FlowExecutionScope::getStatus, toStatus)
            .set(FlowExecutionScope::getUpdateTime, now)
            .setSql("version = version + 1");
        return getMapper().update(null, wrapper) == 1;
    }

    @Override
    public boolean transitionTerminal(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now) {
        LambdaUpdateWrapper<FlowExecutionScope> wrapper = new LambdaUpdateWrapper<FlowExecutionScope>()
            .eq(FlowExecutionScope::getId, id)
            .eq(FlowExecutionScope::getStatus, fromStatus)
            .eq(FlowExecutionScope::getVersion, expectedVersion)
            .set(FlowExecutionScope::getStatus, toStatus)
            .set(FlowExecutionScope::getActiveCount, 0)
            .set(FlowExecutionScope::getUpdateTime, now)
            .setSql("version = version + 1");
        return getMapper().update(null, wrapper) == 1;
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
        LambdaUpdateWrapper<FlowExecutionScope> wrapper = new LambdaUpdateWrapper<FlowExecutionScope>()
            .eq(FlowExecutionScope::getId, id)
            .eq(FlowExecutionScope::getStatus, FlowCons.EXEC_STATUS_RECONFIGURING)
            .eq(FlowExecutionScope::getVersion, expectedVersion)
            .set(FlowExecutionScope::getStatus, FlowCons.EXEC_STATUS_ACTIVE)
            .set(FlowExecutionScope::getActiveCount, newActiveCount)
            .set(FlowExecutionScope::getUpdateTime, now)
            .setSql("version = version + 1");
        return getMapper().update(null, wrapper) == 1;
    }

    @Override
    public int deleteByInstanceIds(List<Long> instanceIds) {
        return getMapper().delete(new LambdaQueryWrapper<FlowExecutionScope>()
            .in(FlowExecutionScope::getInstanceId, instanceIds));
    }
}
