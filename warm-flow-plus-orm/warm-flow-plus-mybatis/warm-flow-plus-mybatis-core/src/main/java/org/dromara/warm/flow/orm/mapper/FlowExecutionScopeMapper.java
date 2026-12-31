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
package org.dromara.warm.flow.orm.mapper;

import org.apache.ibatis.annotations.Param;
import org.dromara.warm.flow.orm.entity.FlowExecutionScope;

import java.util.Date;
import java.util.List;

/**
 * 流程执行作用域 Mapper（MyBatis）。
 *
 * @author may
 */
public interface FlowExecutionScopeMapper extends WarmMapper<FlowExecutionScope> {

    List<FlowExecutionScope> selectByInstanceId(@Param("instanceId") Long instanceId,
                                                @Param("entity") FlowExecutionScope entity);

    List<FlowExecutionScope> selectByParentExecutionId(@Param("parentExecutionId") Long parentExecutionId,
                                                       @Param("entity") FlowExecutionScope entity);

    FlowExecutionScope selectByOwnerTaskId(@Param("ownerTaskId") Long ownerTaskId,
                                           @Param("entity") FlowExecutionScope entity);

    int adjustActiveCount(@Param("id") Long id, @Param("expectedVersion") Integer expectedVersion,
                          @Param("delta") int delta, @Param("now") Date now,
                          @Param("entity") FlowExecutionScope entity);

    int transitionStatus(@Param("id") Long id, @Param("fromStatus") String fromStatus,
                         @Param("toStatus") String toStatus, @Param("expectedVersion") Integer expectedVersion,
                         @Param("now") Date now, @Param("entity") FlowExecutionScope entity);

    int transitionTerminal(@Param("id") Long id, @Param("fromStatus") String fromStatus,
                           @Param("toStatus") String toStatus, @Param("expectedVersion") Integer expectedVersion,
                           @Param("now") Date now, @Param("entity") FlowExecutionScope entity);

    int exitReconfiguring(@Param("id") Long id, @Param("expectedVersion") Integer expectedVersion,
                          @Param("newActiveCount") int newActiveCount, @Param("now") Date now,
                          @Param("entity") FlowExecutionScope entity);

    int deleteByInstanceIds(@Param("instanceIds") List<Long> instanceIds,
                            @Param("entity") FlowExecutionScope entity);

    int updateByInstanceIdsLogic(@Param("instanceIds") List<Long> instanceIds,
                                 @Param("entity") FlowExecutionScope entity,
                                 @Param("logicDeleteValue") String logicDeleteValue,
                                 @Param("logicNotDeleteValue") String logicNotDeleteValue);
}
