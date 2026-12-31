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
package org.dromara.warm.flow.orm.utils;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.entity.RootEntity;
import org.dromara.warm.flow.core.spi.TenantScopeHolder;
import org.dromara.warm.flow.core.utils.StringUtils;

/**
 * mybatis 租户和逻辑删除工具类
 *
 * @author warm
 */
public class TenantDeleteUtil {

    private TenantDeleteUtil() {
    }

    /**
     * 获取 mybatis 查询/写入条件, 根据是否租户（优先后台受控 TenantScopeHolder）或者逻辑删除填充实体。
     *
     * @param <T> 实体类型
     */
    public static <T extends RootEntity> T getEntity(T entity) {
        WarmFlow flowConfig = FlowEngine.getFlowConfig();
        if (flowConfig != null && flowConfig.isLogicDelete()) {
            entity.setDelFlag(flowConfig.getLogicNotDeleteValue());
        }

        String effectiveTenantId = resolveTenantId();
        if (StringUtils.isNotEmpty(effectiveTenantId)) {
            entity.setTenantId(effectiveTenantId);
        }
        return entity;
    }

    /**
     * 解析当前生效租户 ID（后台调度显式绑定的 {@link TenantScopeHolder} 优先，否则回退 {@code FlowEngine.tenantHandler()}）。
     */
    public static String resolveTenantId() {
        return TenantScopeHolder.resolveEffectiveTenantId(FlowEngine.tenantHandler());
    }
}
