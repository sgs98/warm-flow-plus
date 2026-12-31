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
package org.dromara.warm.flow.core.dto;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.constant.EventCons;
import org.dromara.warm.flow.core.constant.FlowCons;
import org.dromara.warm.flow.core.entity.Definition;
import org.dromara.warm.flow.core.entity.EventWait;
import org.dromara.warm.flow.core.entity.ExecutionScope;
import org.dromara.warm.flow.core.entity.HisTask;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Skip;
import org.dromara.warm.flow.core.entity.Task;
import org.dromara.warm.flow.core.entity.User;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.test.FlowTestHarness;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 子流程实体 default 兼容、DefJson 往返清洗、新增服务与内存 DAO 语义测试。
 *
 * @author may
 */
class SubProcessEntityRoundTripTest {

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
    void legacyEntityImplementationsCompileAndReturnNullDefaults() {
        Node legacyNode = new MinimalLegacyNode();
        assertNull(legacyNode.getScopeNodeCode());
        assertSame(legacyNode, legacyNode.setScopeNodeCode("sub_1"));

        Task legacyTask = new MinimalLegacyTask();
        assertNull(legacyTask.getExecutionId());
        assertSame(legacyTask, legacyTask.setExecutionId(10L));

        HisTask legacyHis = new MinimalLegacyHisTask();
        assertNull(legacyHis.getExecutionId());
        assertSame(legacyHis, legacyHis.setExecutionId(10L));

        EventWait legacyWait = new MinimalLegacyEventWait();
        assertNull(legacyWait.getExecutionId());
        assertNull(legacyWait.getWaitKind());
        assertSame(legacyWait, legacyWait.setExecutionId(1L).setWaitKind("EVENT"));
    }

    @Test
    void nodeCopyAndDefJsonRoundTripPreserveScopeNodeCode() {
        Node inner = FlowEngine.newNode()
            .setNodeCode("sub_approve")
            .setNodeName("内部审批")
            .setNodeType(NodeType.BETWEEN.getKey())
            .setScopeNodeCode("embedded_container_1");

        assertEquals("embedded_container_1", inner.copy().getScopeNodeCode());

        Definition def = FlowEngine.newDef()
            .setFlowCode("parent_flow")
            .setFlowName("父流程")
            .setVersion("1");
        def.setNodeList(List.of(inner));

        DefJson defJson = DefJson.copyDef(def);
        assertEquals("embedded_container_1", defJson.getNodeList().get(0).getScopeNodeCode());

        Definition restored = DefJson.copyDef(defJson);
        assertEquals("embedded_container_1", restored.getNodeList().get(0).getScopeNodeCode());
    }

    @Test
    void executionScopeServiceAndEventWaitIsolationWorkInHarness() {
        Date now = new Date();
        ExecutionScope root = FlowEngine.newExecutionScope()
            .setInstanceId(100L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_ROOT)
            .setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1)
            .setVersion(0);
        assertTrue(FlowEngine.executionScopeService().save(root));

        ExecutionScope embedded = FlowEngine.newExecutionScope()
            .setInstanceId(100L)
            .setParentExecutionId(root.getId())
            .setOwnerTaskId(501L)
            .setNodeCode("sub_box")
            .setExecutionType(FlowCons.EXECUTION_TYPE_EMBEDDED)
            .setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1)
            .setVersion(0);
        assertTrue(FlowEngine.executionScopeService().save(embedded));

        // owner_task_id 非空唯一
        ExecutionScope dupOwner = FlowEngine.newExecutionScope()
            .setInstanceId(100L)
            .setParentExecutionId(root.getId())
            .setOwnerTaskId(501L)
            .setExecutionType(FlowCons.EXECUTION_TYPE_EMBEDDED)
            .setStatus(FlowCons.EXEC_STATUS_ACTIVE)
            .setActiveCount(1);
        assertThrows(IllegalStateException.class, () -> FlowEngine.executionScopeService().save(dupOwner));

        // active_count CAS 更新与状态转换
        assertTrue(FlowEngine.executionScopeService().adjustActiveCount(embedded.getId(), 0, 1, now));
        assertFalse(FlowEngine.executionScopeService().adjustActiveCount(embedded.getId(), 0, -1, now));
        assertEquals(2, FlowEngine.executionScopeService().getById(embedded.getId()).getActiveCount());
        assertTrue(FlowEngine.executionScopeService().enterReconfiguring(embedded.getId(), 1, now));
        assertTrue(FlowEngine.executionScopeService().exitReconfiguring(embedded.getId(), 2, 1, now));
        assertEquals(FlowCons.EXEC_STATUS_ACTIVE, FlowEngine.executionScopeService().getById(embedded.getId()).getStatus());

        // 正常事件等待按执行作用域隔离查询
        EventWait eventWait = FlowEngine.newEventWait()
            .setInstanceId(100L)
            .setExecutionId(embedded.getId())
            .setNodeCode("timer_catch")
            .setWaitKind(EventCons.WAIT_KIND_EVENT)
            .setEventType("TIMER_CATCH")
            .setStatus(EventCons.STATUS_WAITING)
            .setVersion(0);
        assertTrue(FlowEngine.eventWaitService().save(eventWait));
        assertEquals(1, harness.eventWaitDao.selectByScope(100L, embedded.getId(), EventCons.WAIT_KIND_EVENT).size());
        assertTrue(harness.eventWaitDao.selectByScope(100L, root.getId(), EventCons.WAIT_KIND_EVENT).isEmpty());
    }

    // ---------- 仅实现旧接口方法的最小桩类，验证新增 default 方法零破坏 ----------

    private static class MinimalLegacyNode implements Node {
        @Override public Long getId() { return null; }
        @Override public Node setId(Long id) { return this; }
        @Override public Date getCreateTime() { return null; }
        @Override public Node setCreateTime(Date createTime) { return this; }
        @Override public Date getUpdateTime() { return null; }
        @Override public Node setUpdateTime(Date updateTime) { return this; }
        @Override public String getCreateBy() { return null; }
        @Override public Node setCreateBy(String createBy) { return this; }
        @Override public String getUpdateBy() { return null; }
        @Override public Node setUpdateBy(String updateBy) { return this; }
        @Override public String getTenantId() { return null; }
        @Override public Node setTenantId(String tenantId) { return this; }
        @Override public String getDelFlag() { return null; }
        @Override public Node setDelFlag(String delFlag) { return this; }
        @Override public Integer getNodeType() { return null; }
        @Override public Node setNodeType(Integer nodeType) { return this; }
        @Override public Long getDefinitionId() { return null; }
        @Override public Node setDefinitionId(Long definitionId) { return this; }
        @Override public String getNodeCode() { return null; }
        @Override public Node setNodeCode(String nodeCode) { return this; }
        @Override public String getNodeName() { return null; }
        @Override public Node setNodeName(String nodeName) { return this; }
        @Override public String getNodeRatio() { return null; }
        @Override public Node setNodeRatio(String nodeRatio) { return this; }
        @Override public String getPermissionFlag() { return null; }
        @Override public Node setPermissionFlag(String permissionFlag) { return this; }
        @Override public String getCoordinate() { return null; }
        @Override public Node setCoordinate(String coordinate) { return this; }
        @Override public String getAnyNodeSkip() { return null; }
        @Override public Node setAnyNodeSkip(String anyNodeSkip) { return this; }
        @Override public String getListenerType() { return null; }
        @Override public Node setListenerType(String listenerType) { return this; }
        @Override public String getListenerPath() { return null; }
        @Override public Node setListenerPath(String listenerPath) { return this; }
        @Override public String getFormCustom() { return null; }
        @Override public Node setFormCustom(String formCustom) { return this; }
        @Override public String getFormPath() { return null; }
        @Override public Node setFormPath(String formPath) { return this; }
        @Override public String getExt() { return null; }
        @Override public Node setExt(String ext) { return this; }
        @Override public String getNodeConfig() { return null; }
        @Override public Node setNodeConfig(String nodeConfig) { return this; }
        @Override public String getEventType() { return null; }
        @Override public Node setEventType(String eventType) { return this; }
        @Override public String getEventName() { return null; }
        @Override public Node setEventName(String eventName) { return this; }
        @Override public String getAttachedToNodeCode() { return null; }
        @Override public Node setAttachedToNodeCode(String attachedToNodeCode) { return this; }
        @Override public Boolean getInterrupting() { return null; }
        @Override public Node setInterrupting(Boolean interrupting) { return this; }
        @Override public List<Skip> getSkipList() { return null; }
        @Override public Node setSkipList(List<Skip> skipList) { return this; }
    }

    private static class MinimalLegacyInstance implements Instance {
        @Override public Long getId() { return null; }
        @Override public Instance setId(Long id) { return this; }
        @Override public Date getCreateTime() { return null; }
        @Override public Instance setCreateTime(Date createTime) { return this; }
        @Override public Date getUpdateTime() { return null; }
        @Override public Instance setUpdateTime(Date updateTime) { return this; }
        @Override public String getCreateBy() { return null; }
        @Override public Instance setCreateBy(String createBy) { return this; }
        @Override public String getUpdateBy() { return null; }
        @Override public Instance setUpdateBy(String updateBy) { return this; }
        @Override public String getTenantId() { return null; }
        @Override public Instance setTenantId(String tenantId) { return this; }
        @Override public String getDelFlag() { return null; }
        @Override public Instance setDelFlag(String delFlag) { return this; }
        @Override public Long getDefinitionId() { return null; }
        @Override public Instance setDefinitionId(Long definitionId) { return this; }
        @Override public String getFlowName() { return null; }
        @Override public Instance setFlowName(String flowName) { return this; }
        @Override public String getBusinessId() { return null; }
        @Override public Instance setBusinessId(String businessId) { return this; }
        @Override public Integer getNodeType() { return null; }
        @Override public Instance setNodeType(Integer nodeType) { return this; }
        @Override public String getNodeCode() { return null; }
        @Override public Instance setNodeCode(String nodeCode) { return this; }
        @Override public String getNodeName() { return null; }
        @Override public Instance setNodeName(String nodeName) { return this; }
        @Override public String getVariable() { return null; }
        @Override public Instance setVariable(String variable) { return this; }
        @Override public String getFlowStatus() { return null; }
        @Override public Instance setFlowStatus(String flowStatus) { return this; }
        @Override public String getFormCustom() { return null; }
        @Override public Instance setFormCustom(String formCustom) { return this; }
        @Override public String getFormPath() { return null; }
        @Override public Instance setFormPath(String formPath) { return this; }
        @Override public String getDefJson() { return null; }
        @Override public Instance setDefJson(String defJson) { return this; }
        @Override public String getExt() { return null; }
        @Override public Instance setExt(String ext) { return this; }
        @Override public Integer getActivityStatus() { return null; }
        @Override public Instance setActivityStatus(Integer activityStatus) { return this; }
    }

    private static class MinimalLegacyTask implements Task {
        @Override public Long getId() { return null; }
        @Override public Task setId(Long id) { return this; }
        @Override public Date getCreateTime() { return null; }
        @Override public Task setCreateTime(Date createTime) { return this; }
        @Override public Date getUpdateTime() { return null; }
        @Override public Task setUpdateTime(Date updateTime) { return this; }
        @Override public String getCreateBy() { return null; }
        @Override public Task setCreateBy(String createBy) { return this; }
        @Override public String getUpdateBy() { return null; }
        @Override public Task setUpdateBy(String updateBy) { return this; }
        @Override public String getTenantId() { return null; }
        @Override public Task setTenantId(String tenantId) { return this; }
        @Override public String getDelFlag() { return null; }
        @Override public Task setDelFlag(String delFlag) { return this; }
        @Override public Long getDefinitionId() { return null; }
        @Override public Task setDefinitionId(Long definitionId) { return this; }
        @Override public Long getInstanceId() { return null; }
        @Override public Task setInstanceId(Long instanceId) { return this; }
        @Override public String getFlowName() { return null; }
        @Override public Task setFlowName(String flowName) { return this; }
        @Override public String getBusinessId() { return null; }
        @Override public Task setBusinessId(String businessId) { return this; }
        @Override public String getNodeCode() { return null; }
        @Override public Task setNodeCode(String nodeCode) { return this; }
        @Override public String getNodeName() { return null; }
        @Override public Task setNodeName(String nodeName) { return this; }
        @Override public Integer getNodeType() { return null; }
        @Override public Task setNodeType(Integer nodeType) { return this; }
        @Override public String getFlowStatus() { return null; }
        @Override public Task setFlowStatus(String flowStatus) { return this; }
        @Override public List<String> getPermissionList() { return null; }
        @Override public Task setPermissionList(List<String> permissionList) { return this; }
        @Override public List<User> getUserList() { return null; }
        @Override public Task setUserList(List<User> userList) { return this; }
        @Override public String getFormCustom() { return null; }
        @Override public Task setFormCustom(String formCustom) { return this; }
        @Override public String getFormPath() { return null; }
        @Override public Task setFormPath(String formPath) { return this; }
    }

    private static class MinimalLegacyHisTask implements HisTask {
        @Override public Long getId() { return null; }
        @Override public HisTask setId(Long id) { return this; }
        @Override public Date getCreateTime() { return null; }
        @Override public HisTask setCreateTime(Date createTime) { return this; }
        @Override public Date getUpdateTime() { return null; }
        @Override public HisTask setUpdateTime(Date updateTime) { return this; }
        @Override public String getTenantId() { return null; }
        @Override public HisTask setTenantId(String tenantId) { return this; }
        @Override public String getDelFlag() { return null; }
        @Override public HisTask setDelFlag(String delFlag) { return this; }
        @Override public Long getDefinitionId() { return null; }
        @Override public HisTask setDefinitionId(Long definitionId) { return this; }
        @Override public String getFlowName() { return null; }
        @Override public HisTask setFlowName(String flowName) { return this; }
        @Override public Long getInstanceId() { return null; }
        @Override public HisTask setInstanceId(Long instanceId) { return this; }
        @Override public String getCooperateType() { return null; }
        @Override public HisTask setCooperateType(String cooperateType) { return this; }
        @Override public Long getTaskId() { return null; }
        @Override public HisTask setTaskId(Long taskId) { return this; }
        @Override public String getBusinessId() { return null; }
        @Override public HisTask setBusinessId(String businessId) { return this; }
        @Override public String getNodeCode() { return null; }
        @Override public HisTask setNodeCode(String nodeCode) { return this; }
        @Override public String getNodeName() { return null; }
        @Override public HisTask setNodeName(String nodeName) { return this; }
        @Override public Integer getNodeType() { return null; }
        @Override public HisTask setNodeType(Integer nodeType) { return this; }
        @Override public String getTargetNodeCode() { return null; }
        @Override public HisTask setTargetNodeCode(String targetNodeCode) { return this; }
        @Override public String getTargetNodeName() { return null; }
        @Override public HisTask setTargetNodeName(String targetNodeName) { return this; }
        @Override public String getApprover() { return null; }
        @Override public HisTask setApprover(String approver) { return this; }
        @Override public String getCollaborator() { return null; }
        @Override public HisTask setCollaborator(String collaborator) { return this; }
        @Override public List<String> getPermissionList() { return null; }
        @Override public HisTask setPermissionList(List<String> permissionList) { return this; }
        @Override public String getSkipType() { return null; }
        @Override public HisTask setSkipType(String skipType) { return this; }
        @Override public String getFlowStatus() { return null; }
        @Override public HisTask setFlowStatus(String flowStatus) { return this; }
        @Override public String getMessage() { return null; }
        @Override public HisTask setMessage(String message) { return this; }
        @Override public String getVariable() { return null; }
        @Override public HisTask setVariable(String variable) { return this; }
        @Override public String getExt() { return null; }
        @Override public HisTask setExt(String ext) { return this; }
        @Override public String getNodeConfig() { return null; }
        @Override public HisTask setNodeConfig(String nodeConfig) { return this; }
        @Override public String getFormCustom() { return null; }
        @Override public HisTask setFormCustom(String formCustom) { return this; }
        @Override public String getFormPath() { return null; }
        @Override public HisTask setFormPath(String formPath) { return this; }
    }

    private static class MinimalLegacyEventWait implements EventWait {
        @Override public Long getId() { return null; }
        @Override public EventWait setId(Long id) { return this; }
        @Override public Date getCreateTime() { return null; }
        @Override public EventWait setCreateTime(Date createTime) { return this; }
        @Override public Date getUpdateTime() { return null; }
        @Override public EventWait setUpdateTime(Date updateTime) { return this; }
        @Override public String getTenantId() { return null; }
        @Override public EventWait setTenantId(String tenantId) { return this; }
        @Override public String getDelFlag() { return null; }
        @Override public EventWait setDelFlag(String delFlag) { return this; }
        @Override public Long getDefinitionId() { return null; }
        @Override public EventWait setDefinitionId(Long definitionId) { return this; }
        @Override public Long getInstanceId() { return null; }
        @Override public EventWait setInstanceId(Long instanceId) { return this; }
        @Override public String getNodeCode() { return null; }
        @Override public EventWait setNodeCode(String nodeCode) { return this; }
        @Override public String getEventType() { return null; }
        @Override public EventWait setEventType(String eventType) { return this; }
        @Override public String getEventName() { return null; }
        @Override public EventWait setEventName(String eventName) { return this; }
        @Override public Long getAttachedTaskId() { return null; }
        @Override public EventWait setAttachedTaskId(Long attachedTaskId) { return this; }
        @Override public String getTriggerType() { return null; }
        @Override public EventWait setTriggerType(String triggerType) { return this; }
        @Override public String getTriggerInterval() { return null; }
        @Override public EventWait setTriggerInterval(String triggerInterval) { return this; }
        @Override public Date getNextTriggerAt() { return null; }
        @Override public EventWait setNextTriggerAt(Date nextTriggerAt) { return this; }
        @Override public String getTimezone() { return null; }
        @Override public EventWait setTimezone(String timezone) { return this; }
        @Override public Integer getRepeatCount() { return null; }
        @Override public EventWait setRepeatCount(Integer repeatCount) { return this; }
        @Override public Integer getMaxRepeatCount() { return null; }
        @Override public EventWait setMaxRepeatCount(Integer maxRepeatCount) { return this; }
        @Override public String getStatus() { return null; }
        @Override public EventWait setStatus(String status) { return this; }
        @Override public Integer getRetryCount() { return null; }
        @Override public EventWait setRetryCount(Integer retryCount) { return this; }
        @Override public Integer getMaxRetryCount() { return null; }
        @Override public EventWait setMaxRetryCount(Integer maxRetryCount) { return this; }
        @Override public Date getRetryAt() { return null; }
        @Override public EventWait setRetryAt(Date retryAt) { return this; }
        @Override public String getLockOwner() { return null; }
        @Override public EventWait setLockOwner(String lockOwner) { return this; }
        @Override public Date getLockUntil() { return null; }
        @Override public EventWait setLockUntil(Date lockUntil) { return this; }
        @Override public Integer getVersion() { return null; }
        @Override public EventWait setVersion(Integer version) { return this; }
        @Override public String getPayload() { return null; }
        @Override public EventWait setPayload(String payload) { return this; }
        @Override public String getLastError() { return null; }
        @Override public EventWait setLastError(String lastError) { return this; }
    }
}
