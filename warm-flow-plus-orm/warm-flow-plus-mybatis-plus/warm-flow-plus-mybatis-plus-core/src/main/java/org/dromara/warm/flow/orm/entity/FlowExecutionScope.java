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
package org.dromara.warm.flow.orm.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;
import org.dromara.warm.flow.core.entity.ExecutionScope;

import java.util.Date;

/**
 * 流程执行作用域实体对象 flow_execution（MyBatis-Plus）。
 *
 * @author may
 */
@Data
@Accessors(chain = true)
@TableName("flow_execution")
public class FlowExecutionScope implements ExecutionScope {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long instanceId;

    private Long parentExecutionId;

    private Long ownerTaskId;

    private String nodeCode;

    private String executionType;

    private String status;

    private Integer activeCount;

    private Integer version;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    @TableLogic(value = "0", delval = "1")
    private String delFlag;

    private String tenantId;
}
