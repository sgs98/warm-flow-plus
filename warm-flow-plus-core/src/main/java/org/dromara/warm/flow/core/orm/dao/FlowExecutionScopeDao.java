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
package org.dromara.warm.flow.core.orm.dao;

import org.dromara.warm.flow.core.entity.ExecutionScope;

import java.util.Date;
import java.util.List;

/**
 * 流程执行作用域 DAO 接口（对应物理表 {@code flow_execution}）。
 * <p>
 * 承载实例根作用域（{@code ROOT}）与内置子流程容器作用域（{@code EMBEDDED}）的持久化、
 * {@code active_count} 路径持有数条件更新、{@code RECONFIGURING} 整作用域替换及 {@code ACTIVE -> COMPLETING} 并发收口仲裁。
 *
 * @author may
 */
public interface FlowExecutionScopeDao<T extends ExecutionScope> extends WarmDao<T> {

    /**
     * 按流程实例主键查询全部执行作用域记录（按创建时间与主键升序）。
     *
     * @param instanceId 流程实例 ID
     * @return 执行作用域列表
     */
    List<T> selectByInstanceId(Long instanceId);

    /**
     * 按父执行作用域主键查询直接子作用域列表。
     *
     * @param parentExecutionId 父作用域 ID
     * @return 直接子作用域列表
     */
    List<T> selectByParentExecutionId(Long parentExecutionId);

    /**
     * 按创建内置子流程调用的父容器等待任务主键精确查询作用域（非空唯一）。
     *
     * @param ownerTaskId 父容器等待任务 ID
     * @return 执行作用域；不存在返回 {@code null}
     */
    T selectByOwnerTaskId(Long ownerTaskId);

    /**
     * 原子调整活跃作用域的活动路径计数：
     * 条件校验 {@code id = ? AND status = 'ACTIVE' AND version = ? AND active_count + delta >= 0}，
     * 命中后将 {@code active_count = active_count + delta} 并递增 {@code version}。
     *
     * @param id              作用域主键
     * @param expectedVersion 期望版本号
     * @param delta           路径变化量（可为 0、正数或负数）
     * @param now             当前时间
     * @return 更新成功返回 {@code true}
     */
    boolean adjustActiveCount(Long id, Integer expectedVersion, int delta, Date now);

    /**
     * 原子切换作用域状态并递增版本号（如 {@code ACTIVE -> COMPLETING}、{@code COMPLETING -> COMPLETED}）。
     *
     * @param id              作用域主键
     * @param fromStatus      期望原状态
     * @param toStatus        目标状态
     * @param expectedVersion 期望版本号
     * @param now             当前时间
     * @return 更新成功返回 {@code true}
     */
    boolean transitionStatus(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now);

    /**
     * 将作用域切换到终态并把 {@code active_count} 归零。
     * <p>默认委托 {@link #transitionStatus} 保持第三方实现兼容；官方适配器同步清零活动路径计数。</p>
     *
     * @param id              作用域主键
     * @param fromStatus      期望原状态
     * @param toStatus        终态（COMPLETED / CANCELLED / ERROR）
     * @param expectedVersion 期望版本号
     * @param now             当前时间
     * @return 更新成功返回 {@code true}
     */
    default boolean transitionTerminal(Long id, String fromStatus, String toStatus, Integer expectedVersion, Date now) {
        return transitionStatus(id, fromStatus, toStatus, expectedVersion, now);
    }

    /**
     * 进入整作用域活动载体替换态（{@code ACTIVE -> RECONFIGURING}，递增版本号），期间抑制 {@code active_count} 归零收口。
     *
     * @param id              作用域主键
     * @param expectedVersion 期望版本号
     * @param now             当前时间
     * @return 切换成功返回 {@code true}
     */
    boolean enterReconfiguring(Long id, Integer expectedVersion, Date now);

    /**
     * 结束整作用域活动载体替换态（{@code RECONFIGURING -> ACTIVE}，一次性写入新的 {@code active_count} 并递增版本号）。
     *
     * @param id              作用域主键
     * @param expectedVersion 期望版本号（进入 RECONFIGURING 后的版本）
     * @param newActiveCount  重建后的新路径持有数（必须大于等于 0）
     * @param now             当前时间
     * @return 切换成功返回 {@code true}
     */
    boolean exitReconfiguring(Long id, Integer expectedVersion, int newActiveCount, Date now);

    /**
     * 根据流程实例 ID 集合批量删除执行作用域记录（供终态整树清理使用）。
     *
     * @param instanceIds 流程实例 ID 集合
     * @return 受影响行数
     */
    int deleteByInstanceIds(List<Long> instanceIds);
}
