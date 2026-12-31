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
package org.dromara.warm.flow.core.service.impl;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 驳回直返按 executionId 分槽隔离测试。
 *
 * @author may
 */
class RejectReturnRuntimeScopedTest {

    @Test
    void scopesAreIsolatedAndClearedIndependently() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            Instance instance = FlowEngine.newIns().setVariable("{\"biz\":1}");
            RejectReturnRuntime.put(instance, 10L, "A", 100L, 1L, "D");
            RejectReturnRuntime.put(instance, 20L, "A", 200L, 2L, "D");
            assertTrue(RejectReturnRuntime.hasPending(instance, 10L));
            assertTrue(RejectReturnRuntime.hasPending(instance, 20L));
            assertEquals(1L, RejectReturnRuntime.find(instance, 10L, "A", 100L).orElseThrow().sourceTaskId());
            assertEquals(2L, RejectReturnRuntime.find(instance, 20L, "A", 200L).orElseThrow().sourceTaskId());
            assertTrue(RejectReturnRuntime.find(instance, 10L, "A", 200L).isEmpty());
            assertThrows(FlowException.class,
                () -> RejectReturnRuntime.put(instance, 10L, "A", 101L, 3L, "D"));
            RejectReturnRuntime.clearScope(instance, 10L);
            assertFalse(RejectReturnRuntime.hasPending(instance, 10L));
            assertTrue(RejectReturnRuntime.hasPending(instance, 20L));
            assertTrue(RejectReturnRuntime.hasPending(instance));
            RejectReturnRuntime.clearScope(instance, 20L);
            assertFalse(RejectReturnRuntime.hasPending(instance));
            assertEquals(1, ((Number) instance.getVariableMap().get("biz")).intValue());
        }
    }

    @Test
    void legacyTopLevelAndScopedSlotsCoexist() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            Instance instance = FlowEngine.newIns().setVariable("{}");
            RejectReturnRuntime.put(instance, "A", 100L, 1L, "D");
            RejectReturnRuntime.put(instance, 30L, "A", 300L, 3L, "D");
            assertTrue(RejectReturnRuntime.hasPending(instance));
            assertTrue(RejectReturnRuntime.find(instance, "A", 100L).isPresent());
            assertTrue(RejectReturnRuntime.find(instance, 30L, "A", 300L).isPresent());
            assertTrue(RejectReturnRuntime.find(instance, 30L, "A", 100L).isEmpty());
            RejectReturnRuntime.remove(instance, "A", 100L);
            assertFalse(RejectReturnRuntime.hasPending(instance, null));
            assertTrue(RejectReturnRuntime.hasPending(instance, 30L));
        }
    }
}
