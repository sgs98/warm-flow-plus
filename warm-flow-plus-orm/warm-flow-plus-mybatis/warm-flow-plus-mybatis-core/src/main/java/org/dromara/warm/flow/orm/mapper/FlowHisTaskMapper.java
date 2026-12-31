/*
 *    Copyright 2024-2025, Warm-Flow (290631660@qq.com).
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
import org.dromara.warm.flow.orm.entity.FlowHisTask;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;

/**
 * 历史任务 Mapper。
 *
 * @author warm
 */
public interface FlowHisTaskMapper extends WarmMapper<FlowHisTask> {

    List<FlowHisTask> getNoReject(@Param("instanceId") Long instanceId, @Param("entity") FlowHisTask entity);

    List<FlowHisTask> getByInsAndNodeCodes(@Param("instanceId") Long instanceId,
                                           @Param("nodeCodes") List<String> nodeCodes,
                                           @Param("entity") FlowHisTask entity);

    int deleteByInsIds(@Param("instanceIds") List<Long> instanceIds, @Param("entity") FlowHisTask entity);

    int updateByInsIdsLogic(@Param("instanceIds") Collection<? extends Serializable> instanceIds,
                            @Param("entity") FlowHisTask entity,
                            @Param("logicDeleteValue") String logicDeleteValue,
                            @Param("logicNotDeleteValue") String logicNotDeleteValue);

    List<FlowHisTask> listByTaskIdAndCooperateTypes(@Param("cooperateTypes") String[] cooperateTypes,
                                                    @Param("entity") FlowHisTask entity);

    List<FlowHisTask> selectByScope(@Param("instanceId") Long instanceId, @Param("executionId") Long executionId,
                                    @Param("nodeCodes") List<String> nodeCodes, @Param("entity") FlowHisTask entity);
}
