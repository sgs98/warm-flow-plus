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
package org.dromara.warm.flow.core.entity;

import java.util.Date;

/**
 * 流程执行作用域实体对象 flow_execution。
 * <p>
 * 持久化实例根作用域（{@code ROOT}）与每次进入内置子流程容器创建的子作用域（{@code EMBEDDED}），
 * 通过 {@code parentExecutionId} 形成作用域调用树，并以 {@code activeCount + version} 原子仲裁路径收口。
 * 命名为 {@code ExecutionScope} 以避免与 {@code core.service.impl} 包内单次操作聚合类重名。
 *
 * @author may
 */
public interface ExecutionScope extends RootEntity {

    @Override
    Long getId();

    @Override
    ExecutionScope setId(Long id);

    @Override
    Date getCreateTime();

    @Override
    ExecutionScope setCreateTime(Date createTime);

    @Override
    Date getUpdateTime();

    @Override
    ExecutionScope setUpdateTime(Date updateTime);

    @Override
    String getTenantId();

    @Override
    ExecutionScope setTenantId(String tenantId);

    @Override
    String getDelFlag();

    @Override
    ExecutionScope setDelFlag(String delFlag);

    /**
     * 获取所属流程实例主键。
     *
     * @return 流程实例 ID
     */
    Long getInstanceId();

    ExecutionScope setInstanceId(Long instanceId);

    /**
     * 获取父执行作用域主键；根作用域（{@code ROOT}）为 {@code null}。
     *
     * @return 父作用域 ID
     */
    Long getParentExecutionId();

    ExecutionScope setParentExecutionId(Long parentExecutionId);

    /**
     * 获取创建本次内置子流程调用的父容器等待任务主键；根作用域为 {@code null}。
     *
     * @return 父容器等待任务 ID
     */
    Long getOwnerTaskId();

    ExecutionScope setOwnerTaskId(Long ownerTaskId);

    /**
     * 获取创建该作用域的内置子流程容器节点编码；根作用域为 {@code null}。
     *
     * @return 容器节点编码
     */
    String getNodeCode();

    ExecutionScope setNodeCode(String nodeCode);

    /**
     * 获取作用域类型（{@code ROOT} / {@code EMBEDDED}）。
     *
     * @return 作用域类型
     */
    String getExecutionType();

    ExecutionScope setExecutionType(String executionType);

    /**
     * 获取作用域生命周期状态（{@code ACTIVE} / {@code RECONFIGURING} / {@code COMPLETING} /
     * {@code COMPLETED} / {@code CANCELLED} / {@code ERROR}）。
     *
     * @return 作用域状态
     */
    String getStatus();

    ExecutionScope setStatus(String status);

    /**
     * 获取当前作用域的活动业务路径持有数。
     *
     * @return 活动路径计数
     */
    Integer getActiveCount();

    ExecutionScope setActiveCount(Integer activeCount);

    /**
     * 获取乐观锁版本号。
     *
     * @return 版本号
     */
    Integer getVersion();

    ExecutionScope setVersion(Integer version);
}
