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
import org.dromara.warm.flow.core.constant.EventCons;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ExecutionScope active_count 核心计数协议测试。
 *
 * @author may
 */
class ExecutionScopeActiveCountTest {

    @Test
    void oneInOneOutAndParallelSplitAndEndCompletion() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            ExecutionScopeCoordinator coordinator = new ExecutionScopeCoordinator();
            ExecutionScope root = coordinator.createRoot(100L, null, new Date());
            assertEquals(1, root.getActiveCount());
            assertEquals(0, root.getVersion());

            assertTrue(coordinator.split(root.getId(), 3));
            ExecutionScope split = coordinator.requireScope(root.getId());
            assertEquals(3, split.getActiveCount());
            assertEquals(1, split.getVersion());

            assertTrue(coordinator.adjust(root.getId(), 0));
            assertEquals(3, coordinator.requireScope(root.getId()).getActiveCount());

            assertEquals(ExecutionScopeCoordinator.EndResult.ARRIVED, coordinator.arriveEnd(root.getId()));
            assertEquals(ExecutionScopeCoordinator.EndResult.ARRIVED, coordinator.arriveEnd(root.getId()));
            assertEquals(ExecutionScopeCoordinator.EndResult.COMPLETED_WON, coordinator.arriveEnd(root.getId()));
            ExecutionScope completing = coordinator.requireScope(root.getId());
            assertEquals(0, completing.getActiveCount());
            assertEquals(FlowCons.EXEC_STATUS_COMPLETING, completing.getStatus());
            assertEquals(ExecutionScopeCoordinator.EndResult.LOST, coordinator.arriveEnd(root.getId()));

            assertTrue(coordinator.finishScope(root.getId(), FlowCons.EXEC_STATUS_COMPLETED));
            assertEquals(FlowCons.EXEC_STATUS_COMPLETED, coordinator.requireScope(root.getId()).getStatus());
        }
    }

    @Test
    void joinCountsTasksAndDeadEventWaitsAndAbsorbsBranch() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            ExecutionScopeCoordinator coordinator = new ExecutionScopeCoordinator();
            ExecutionScope root = coordinator.createRoot(101L, null, new Date());
            FlowEngine.taskService().save(FlowEngine.newTask().setId(1L).setInstanceId(101L)
                .setExecutionId(root.getId()).setNodeCode("A").setNodeType(1));
            FlowEngine.eventWaitService().save(FlowEngine.newEventWait().setId(2L).setInstanceId(101L)
                .setExecutionId(root.getId()).setWaitKind(EventCons.WAIT_KIND_EVENT)
                .setEventType("TIMER_CATCH").setNodeCode("B").setStatus(EventCons.STATUS_DEAD));
            FlowEngine.eventWaitService().save(FlowEngine.newEventWait().setId(3L).setInstanceId(101L)
                .setExecutionId(root.getId()).setWaitKind(EventCons.WAIT_KIND_EVENT)
                .setEventType("TIMER_BOUNDARY").setNodeCode("A").setStatus(EventCons.STATUS_WAITING));

            ScopeActivityRepository repository = new ScopeActivityRepository();
            assertTrue(coordinator.split(root.getId(), 2));
            assertEquals(2, repository.countActiveCarriers(101L, root.getId(), List.of("A", "B"), null, null));
            assertTrue(coordinator.adjust(root.getId(), -1));
            FlowEngine.taskService().removeById(1L);
            assertEquals(1, repository.countActiveCarriers(101L, root.getId(), List.of("A", "B"), null, null));
            assertEquals(1, coordinator.requireScope(root.getId()).getActiveCount());
        }
    }

    @Test
    void implicitRootAndRealRootCannotMix() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            ExecutionScopeCoordinator coordinator = new ExecutionScopeCoordinator();
            ExecutionScope root = coordinator.createRoot(102L, null, new Date());
            FlowEngine.taskService().save(FlowEngine.newTask().setId(4L).setInstanceId(102L)
                .setExecutionId(null).setNodeCode("legacy").setNodeType(1));
            ScopeActivityRepository repository = new ScopeActivityRepository();
            FlowException error = assertThrows(FlowException.class,
                () -> repository.activeTasks(102L, root.getId(), null));
            assertTrue(error.getMessage().contains("混用"));

            FlowEngine.taskService().removeById(4L);
            FlowEngine.taskService().save(FlowEngine.newTask().setId(5L).setInstanceId(103L)
                .setExecutionId(null).setNodeCode("legacy").setNodeType(1));
            assertEquals(1, repository.activeTasks(103L, null, null).size());
            assertThrows(FlowException.class, () -> repository.activeTasks(103L, 999L, null));
        }
    }

    @Test
    void concurrentEndBranchesAndInterruptHaveSingleWinner() throws Exception {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            ExecutionScopeCoordinator coordinator = new ExecutionScopeCoordinator();
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                for (int round = 0; round < 20; round++) {
                    ExecutionScope splitRoot = coordinator.createRoot(200L + round * 2L, null, new Date());
                    assertTrue(coordinator.split(splitRoot.getId(), 2));
                    java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
                    java.util.concurrent.Future<ExecutionScopeCoordinator.EndResult> f1 = pool.submit(() -> {
                        start.await();
                        return coordinator.arriveEnd(splitRoot.getId());
                    });
                    java.util.concurrent.Future<ExecutionScopeCoordinator.EndResult> f2 = pool.submit(() -> {
                        start.await();
                        return coordinator.arriveEnd(splitRoot.getId());
                    });
                    start.countDown();
                    ExecutionScopeCoordinator.EndResult r1 = f1.get();
                    ExecutionScopeCoordinator.EndResult r2 = f2.get();
                    assertFalse(r1 == ExecutionScopeCoordinator.EndResult.COMPLETED_WON
                            && r2 == ExecutionScopeCoordinator.EndResult.COMPLETED_WON,
                        "concurrent END must have at most one winner: " + r1 + "/" + r2);
                    ExecutionScope afterEnds = coordinator.requireScope(splitRoot.getId());
                    assertEquals(FlowCons.EXEC_STATUS_COMPLETING, afterEnds.getStatus(),
                        "concurrent END results: " + r1 + "/" + r2);
                    assertEquals(0, afterEnds.getActiveCount());

                    ExecutionScope raceRoot = coordinator.createRoot(300L + round * 2L, null, new Date());
                    java.util.concurrent.CountDownLatch raceStart = new java.util.concurrent.CountDownLatch(1);
                    java.util.concurrent.Future<ExecutionScopeCoordinator.EndResult> endFuture = pool.submit(() -> {
                        raceStart.await();
                        return coordinator.arriveEnd(raceRoot.getId());
                    });
                    java.util.concurrent.Future<Boolean> interruptFuture = pool.submit(() -> {
                        raceStart.await();
                        return coordinator.claimInterrupt(raceRoot.getId());
                    });
                    raceStart.countDown();
                    ExecutionScopeCoordinator.EndResult endResult = endFuture.get();
                    boolean interruptWon = interruptFuture.get();
                    assertTrue((endResult == ExecutionScopeCoordinator.EndResult.COMPLETED_WON) ^ interruptWon,
                        "END vs interrupt must have single winner: " + endResult + "/" + interruptWon);
                    assertEquals(FlowCons.EXEC_STATUS_COMPLETING,
                        coordinator.requireScope(raceRoot.getId()).getStatus());
                }
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void cancelTreeClearsActiveCountAndHandlesReconfiguringScope() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            ExecutionScopeCoordinator coordinator = new ExecutionScopeCoordinator();
            ExecutionScope root = coordinator.createRoot(105L, null, new Date());
            assertTrue(coordinator.split(root.getId(), 3));
            assertEquals(3, coordinator.requireScope(root.getId()).getActiveCount());

            assertTrue(coordinator.enterReconfiguring(root.getId()));
            assertEquals(FlowCons.EXEC_STATUS_RECONFIGURING, coordinator.requireScope(root.getId()).getStatus());
            assertTrue(coordinator.cancelTree(root.getId(), FlowCons.EXEC_STATUS_CANCELLED));
            ExecutionScope after = coordinator.requireScope(root.getId());
            assertEquals(FlowCons.EXEC_STATUS_CANCELLED, after.getStatus());
            assertEquals(0, after.getActiveCount());
        }
    }

    @Test
    void embeddedCreationEnforcesMaxDepthAndParentActive() {
        try (FlowTestHarness ignored = new FlowTestHarness()) {
            ExecutionScopeCoordinator coordinator = new ExecutionScopeCoordinator();
            ExecutionScope root = coordinator.createRoot(104L, null, new Date());
            Long parentId = root.getId();
            for (int level = 1; level <= 10; level++) {
                long taskId = 10L + level;
                String code = "c" + level;
                FlowEngine.taskService().save(FlowEngine.newTask().setId(taskId).setInstanceId(104L)
                    .setNodeCode(code).setNodeType(1));
                parentId = coordinator.createEmbedded(104L, parentId, taskId, code, null, new Date()).getId();
                assertEquals(level, coordinator.depthOf(parentId));
            }
            Long deepest = parentId;
            assertThrows(FlowException.class, () -> coordinator.createEmbedded(104L, deepest, 21L,
                "c11", null, new Date()));

            assertTrue(coordinator.cancelTree(root.getId(), FlowCons.EXEC_STATUS_CANCELLED));
            assertEquals(FlowCons.EXEC_STATUS_CANCELLED, coordinator.requireScope(root.getId()).getStatus());
            assertEquals(FlowCons.EXEC_STATUS_CANCELLED, coordinator.requireScope(deepest).getStatus());
        }
    }
}
