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
package org.dromara.warm.flow.core.service;

import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.orm.service.IWarmService;

import java.util.Date;
import java.util.List;

/**
 * 流程执行作用域服务接口。
 *
 * @author may
 */
public interface ExecutionScopeService extends IWarmService<ExecutionScope> {

    /**
     * 按流程实例查询全部执行作用域记录（按创建顺序）。
     *
     * @param instanceId 流程实例主键
     * @return 作用域列表
     */
    List<ExecutionScope> listByInstanceId(Long instanceId);

    /**
     * 按父执行作用域查询全部直接子作用域记录。
     *
     * @param parentExecutionId 父作用域主键
     * @return 直接子作用域列表
     */
    List<ExecutionScope> listByParentExecutionId(Long parentExecutionId);

    /**
     * 按内置子流程父容器等待任务主键查询对应的唯一作用域。
     *
     * @param ownerTaskId 父容器等待任务主键
     * @return 执行作用域；不存在返回 {@code null}
     */
    ExecutionScope getByOwnerTaskId(Long ownerTaskId);

    /**
     * 原子调整活跃作用域的活动路径计数。
     */
    boolean adjustActiveCount(Long id, Integer expectedVersion, int delta, Date now);

    /**
     * 原子切换作用域状态并递增版本。
     */
    boolean transitionStatus(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now);

    /**
     * 将作用域切换到终态并把活动路径计数归零。
     */
    default boolean transitionTerminal(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now) {
        return transitionStatus(id, fromStatus, toStatus, expectedVersion, now);
    }

    /**
     * 进入整作用域替换态（{@code ACTIVE -> RECONFIGURING}）。
     */
    boolean enterReconfiguring(Long id, Integer expectedVersion, Date now);

    /**
     * 结束整作用域替换态（{@code RECONFIGURING -> ACTIVE}）并一次性设置新计数。
     */
    boolean exitReconfiguring(Long id, Integer expectedVersion, int newActiveCount, Date now);

    /**
     * 按流程实例主键集合批量删除执行作用域。
     */
    boolean deleteByInstanceIds(List<Long> instanceIds);
}
