package org.dromara.warm.flow.core.service.impl;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.capability.FlowCapability;
import org.dromara.warm.flow.core.capability.FlowCapabilityRegistry;
import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.constant.ExceptionCons;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.entity.RootEntity;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.dromara.warm.flow.core.test.TestFlows;
import org.dromara.warm.flow.core.workflow.context.WorkflowContext;

import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * revoke 撤回路径特征测试：锁定发起人校验、任务列表查询基线（R3 后复用监听器前快照，仅 1 次）、
 * 撤回后回到起始节点的终态与监听器可见性。
 *
 * @author warm
 */
class RevokeCharacteristicTest {

    private FlowTestHarness harness;

    @BeforeEach
    void setUp() {
        harness = new FlowTestHarness();
    }

    @AfterEach
    void tearDown() {
        harness.close();
    }

    @Test
    void nonPromoterWithoutIgnore_throwsNotDefPromoter() {
        Instance instance = TestFlows.start("revoke1", "biz-r1");

        // 发起人校验仅在未忽略权限时执行：非发起人（createBy != handler）拦截
        WorkflowContext context = new WorkflowContext();
        context.setHandler("lisi");
        FlowException ex = assertThrows(FlowException.class,
                () -> FlowEngine.taskService().revoke(instance.getId(), context));
        assertEquals(ExceptionCons.NOT_DEF_PROMOTER_NOT_CANCEL, ex.getMessage());
    }

    @Test
    void nonPromoterWithIgnore_canRevoke() {
        Instance instance = TestFlows.start("revokeIgnore", "biz-r-ignore");

        // ignore 表示忽略权限与协作规则：非发起人（如超管代撤销）也应放行
        WorkflowContext context = new WorkflowContext();
        context.setHandler("lisi");
        context.setIgnore(true);
        Instance revoked = FlowEngine.taskService().revoke(instance.getId(), context);

        assertEquals("cancel", revoked.getFlowStatus(), "ignore=true 时撤回应跳过发起人校验");
    }

    @Test
    void finishedFlow_throwsFlowFinish() {
        Instance instance = TestFlows.start("revoke2", "biz-r2");
        Task task = TestFlows.currentTask(instance.getId());
        TestFlows.pass(task.getId(), TestFlows.HANDLER);

        FlowException ex = assertThrows(FlowException.class,
                () -> FlowEngine.taskService().revoke(instance.getId(), TestFlows.context(TestFlows.HANDLER)));
        assertEquals(ExceptionCons.FLOW_FINISH, ex.getMessage());
    }

    @Test
    void revokeAbortsBeforeWritingWhenRootScopeCannotBeReconfigured() {
        enableSubProcess();
        Instance instance = TestFlows.start("revokeScopeRace", "biz-revoke-scope-race");
        ExecutionScope root = harness.executionScopeDao.selectByInstanceId(instance.getId()).get(0);
        assertEquals(FlowCons.EXECUTION_TYPE_ROOT, root.getExecutionType());
        harness.executionScopeDao.beforeEnterReconfiguring(() -> {
            ExecutionScope current = harness.executionScopeDao.selectById(root.getId());
            assertTrue(harness.executionScopeDao.transitionStatus(root.getId(), FlowCons.EXEC_STATUS_ACTIVE,
                FlowCons.EXEC_STATUS_COMPLETING, current.getVersion(), new Date()));
        });
        assertRevokeLeavesSnapshotUnchanged(instance);
    }

    private void assertRevokeLeavesSnapshotUnchanged(Instance instance) {
        List<Long> taskIds = ids(harness.taskDao.all());
        List<Long> userIds = ids(harness.userDao.all());
        List<Long> historyIds = ids(harness.hisTaskDao.all());
        List<Long> waitIds = ids(harness.eventWaitDao.all());
        String nodeCode = harness.insDao.raw(instance.getId()).getNodeCode();

        assertThrows(FlowException.class,
            () -> FlowEngine.taskService().revoke(instance.getId(), TestFlows.context(TestFlows.HANDLER)));

        assertEquals(taskIds, ids(harness.taskDao.all()), "失败撤回应保留原待办");
        assertEquals(userIds, ids(harness.userDao.all()), "失败撤回应保留原办理人");
        assertEquals(historyIds, ids(harness.hisTaskDao.all()), "失败撤回不得写历史");
        assertEquals(waitIds, ids(harness.eventWaitDao.all()), "失败撤回不得清理事件等待");
        assertEquals(nodeCode, harness.insDao.raw(instance.getId()).getNodeCode(), "失败撤回不得更新实例位置");
        assertEquals(FlowCons.EXEC_STATUS_COMPLETING,
            harness.executionScopeDao.selectByInstanceId(instance.getId()).get(0).getStatus());
    }

    private static List<Long> ids(List<? extends RootEntity> entities) {
        return entities.stream().map(RootEntity::getId).sorted().toList();
    }

    private void enableSubProcess() {
        WarmFlow config = new WarmFlow();
        FlowEngine.setFlowConfig(config);
        FlowCapabilityRegistry.registerAll(FlowCapability.SUB_PROCESS_STORAGE_V1,
            FlowCapability.FLOW_MUTATION_TX_V1, FlowCapability.SUB_PROCESS_RUNTIME_V1);
    }

    @Test
    void happyPath_locksFinalStateAndListenerVisibility() {
        Instance instance = TestFlows.start("revoke3", "biz-r3");
        harness.reset();

        FlowEngine.taskService().revoke(instance.getId(), TestFlows.context(TestFlows.HANDLER));

        // 实际撤回语义：回到「开始节点的下一节点」（apply），仅一条待办
        assertEquals(1, harness.taskDao.size(), "撤回后应有一条待办");
        Task revoked = harness.taskDao.all().get(0);
        assertEquals("apply", revoked.getNodeCode());
        Instance persisted = harness.insDao.raw(instance.getId());
        assertEquals("apply", persisted.getNodeCode());
        // 撤回的实例维度是「撤销」，与被撤回归档的 cancel 留痕同码；落回申请人只是位置信息
        assertEquals("cancel", persisted.getFlowStatus(), "撤回后实例状态应为撤销，不应停在审批中");
        assertTrue(harness.userDao.size() >= 1, "撤回后应生成新待办办理人");

        // start 阶段 PASS 历史 + 撤回历史
        assertTrue(harness.hisTaskDao.size() >= 2, "start 历史 + 撤回历史");
    }

    @Test
    void happyPath_locksSingleTaskQueryBaseline() {
        Instance instance = TestFlows.start("revoke4", "biz-r4");
        harness.reset();

        FlowEngine.taskService().revoke(instance.getId(), TestFlows.context(TestFlows.HANDLER));

        // R3 后基线：复用监听器执行前的待办快照，仅 1 次任务列表查询（改造前为 2 次）
        assertEquals(1, harness.daoLog.stream().filter(l -> l.startsWith("TaskMemDao.selectList")).count(),
                "revoke 任务列表查询基线（R3 改造后为 1 次）: " + harness.daoLog);
    }

    @Test
    void resubmitAfterRevoke_isNotBlockedAsFinished() {
        Instance instance = TestFlows.startRejectFlow("revoke6", "biz-r6");
        // 先办到 audit，再从 audit 撤回，实例落回 apply 且状态为 cancel
        TestFlows.pass(TestFlows.currentTask(instance.getId()).getId(), TestFlows.HANDLER);
        FlowEngine.taskService().revoke(instance.getId(), TestFlows.context(TestFlows.HANDLER));

        Task resubmit = TestFlows.currentTask(instance.getId());
        assertEquals("apply", resubmit.getNodeCode());

        // 撤销不是终态：申请人修改后重新提交应正常流转，不能再抛「流程已完成！」
        Instance resumed = TestFlows.pass(resubmit.getId(), TestFlows.HANDLER);
        assertEquals("waiting", resumed.getFlowStatus());
        assertEquals("audit", TestFlows.currentTask(instance.getId()).getNodeCode());
    }

    @Test
    void noPendingTask_throwsNotFoundFlowTask() {
        Instance instance = TestFlows.start("revoke5", "biz-r5");
        TestFlows.pendingTasks(instance.getId()).forEach(t -> harness.taskDao.removeRaw(t.getId()));

        // 实例仍激活，但待办被清空：撤回在待办空校验处拦截
        FlowException ex = assertThrows(FlowException.class,
                () -> FlowEngine.taskService().revoke(instance.getId(), TestFlows.context(TestFlows.HANDLER)));
        assertEquals(ExceptionCons.NOT_FOUND_FLOW_TASK, ex.getMessage());
    }
}
