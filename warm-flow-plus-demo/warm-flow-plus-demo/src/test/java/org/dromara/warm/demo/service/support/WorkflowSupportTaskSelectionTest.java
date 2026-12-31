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
package org.dromara.warm.demo.service.support;

import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Task;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 实例当前待办选择测试。
 *
 * @author warm
 */
class WorkflowSupportTaskSelectionTest {

    @Test
    void selectsTaskForCurrentNodeInsteadOfEarlierParentSubprocessWaitTask() {
        Instance instance = mock(Instance.class);
        when(instance.getNodeCode()).thenReturn("embedded-approval");
        Task parentWaitTask = task(10L, "subprocess-container");
        Task currentEmbeddedTask = task(20L, "embedded-approval");

        Task selected = WorkflowSupport.currentTaskForInstance(instance,
            List.of(parentWaitTask, currentEmbeddedTask)).orElseThrow();

        assertEquals(20L, selected.getId());
        assertEquals("embedded-approval", selected.getNodeCode());
    }

    @Test
    void returnsNoTaskWhenNoActiveTaskMatchesCurrentInstanceNode() {
        Instance instance = mock(Instance.class);
        when(instance.getNodeCode()).thenReturn("current-node");

        assertNull(WorkflowSupport.currentTaskForInstance(instance,
            List.of(task(10L, "stale-parent-node"))).orElse(null));
    }

    private Task task(Long id, String nodeCode) {
        Task task = mock(Task.class);
        when(task.getId()).thenReturn(id);
        when(task.getNodeCode()).thenReturn(nodeCode);
        return task;
    }
}
