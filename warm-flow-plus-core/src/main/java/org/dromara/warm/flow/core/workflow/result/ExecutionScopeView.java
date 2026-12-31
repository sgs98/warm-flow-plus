/*
 *    Copyright 2026, may (1742057357@qq.com).
 *    Licensed under the Apache License, Version 2.0.
 */
package org.dromara.warm.flow.core.workflow.result;

import lombok.Data;
import org.dromara.warm.flow.core.entity.ExecutionScope;

import java.util.Date;

/** 执行作用域对外视图。 @author may */
@Data
public class ExecutionScopeView {
    private Long id;
    private Long instanceId;
    private Long parentExecutionId;
    private Long ownerTaskId;
    private String nodeCode;
    private String executionType;
    private String status;
    private Integer activeCount;
    private Integer version;
    private Date createTime;
    private Date updateTime;

    public static ExecutionScopeView from(ExecutionScope scope) {
        ExecutionScopeView view = new ExecutionScopeView();
        view.setId(scope.getId());
        view.setInstanceId(scope.getInstanceId());
        view.setParentExecutionId(scope.getParentExecutionId());
        view.setOwnerTaskId(scope.getOwnerTaskId());
        view.setNodeCode(scope.getNodeCode());
        view.setExecutionType(scope.getExecutionType());
        view.setStatus(scope.getStatus());
        view.setActiveCount(scope.getActiveCount());
        view.setVersion(scope.getVersion());
        view.setCreateTime(scope.getCreateTime());
        view.setUpdateTime(scope.getUpdateTime());
        return view;
    }
}
