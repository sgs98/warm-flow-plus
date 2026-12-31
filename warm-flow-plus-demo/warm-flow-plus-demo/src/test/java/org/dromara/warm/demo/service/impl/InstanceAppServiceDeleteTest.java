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
package org.dromara.warm.demo.service.impl;

import org.dromara.warm.demo.common.BizException;
import org.dromara.warm.demo.mapper.DemoInstanceLockMapper;
import org.dromara.warm.demo.service.support.WorkflowSupport;
import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.service.InsService;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Demo 实例删除必须委托引擎级联删除，统一清理等待事件、执行作用域等运行数据。
 *
 * @author may
 */
class InstanceAppServiceDeleteTest {

    private static InstanceAppServiceImpl service(WorkflowSupport support) {
        return new InstanceAppServiceImpl(mock(DemoInstanceLockMapper.class), support);
    }

    @Test
    void singleDeleteDelegatesToEngineRemove() {
        WorkflowSupport support = mock(WorkflowSupport.class);
        try (MockedStatic<FlowEngine> engine = mockStatic(FlowEngine.class)) {
            InsService insService = mock(InsService.class);
            engine.when(FlowEngine::insService).thenReturn(insService);
            when(insService.remove(List.of(7L))).thenReturn(true);

            service(support).removeInstance(7L);
            verify(insService).remove(List.of(7L));
        }
        verify(support).requireInstance(7L);
    }

    @Test
    void batchDeleteNormalizesIdsAndDelegatesToEngineRemove() {
        WorkflowSupport support = mock(WorkflowSupport.class);
        try (MockedStatic<FlowEngine> engine = mockStatic(FlowEngine.class)) {
            InsService insService = mock(InsService.class);
            engine.when(FlowEngine::insService).thenReturn(insService);
            List<Long> expected = List.of(7L, 8L);
            when(insService.remove(expected)).thenReturn(true);

            int removed = service(support).removeInstances(Arrays.asList(7L, 8L, null, 7L));

            assertEquals(2, removed);
            verify(insService).remove(expected);
            verify(support).requireInstance(7L);
            verify(support).requireInstance(8L);
        }
    }

    @Test
    void engineRemovalFailureReturnsBusinessError() {
        WorkflowSupport support = mock(WorkflowSupport.class);
        try (MockedStatic<FlowEngine> engine = mockStatic(FlowEngine.class)) {
            InsService insService = mock(InsService.class);
            engine.when(FlowEngine::insService).thenReturn(insService);
            when(insService.remove(List.of(7L))).thenThrow(new FlowException("流程实例删除失败"));

            BizException error = assertThrows(BizException.class, () -> service(support).removeInstance(7L));

            assertEquals(400, error.getCode());
            assertTrue(error.getMessage().contains("删除失败"));
        }
    }
}
