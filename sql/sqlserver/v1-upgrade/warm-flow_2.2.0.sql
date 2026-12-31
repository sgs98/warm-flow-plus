-- ============================================================
-- Warm-Flow-Plus 2.2.0 SQL Server 增量升级脚本
-- 适用：从 2.1.2 / 2.1.3 升级到 2.2.0（内置子流程 Embedded Sub-Process 存储底座）。
-- 所有新增列均可空，不回填存量数据；子流程默认开启，无需额外配置启用开关。
-- ============================================================

-- ---- 1. 流程节点表：内置子流程成员作用域 ----
ALTER TABLE dbo.flow_node ADD scope_node_code nvarchar(100) NULL;
GO

-- ---- 2. 待办任务表与历史任务表：所属执行作用域 ----
ALTER TABLE dbo.flow_task ADD execution_id bigint NULL;
GO
CREATE NONCLUSTERED INDEX idx_flow_task_ins_exec ON dbo.flow_task (instance_id ASC, execution_id ASC);
GO

ALTER TABLE dbo.flow_his_task ADD execution_id bigint NULL;
GO
CREATE NONCLUSTERED INDEX idx_flow_his_task_ins_exec ON dbo.flow_his_task (instance_id ASC, execution_id ASC);
GO

-- ---- 3. 事件等待表：按执行作用域隔离等待记录 ----
ALTER TABLE dbo.flow_event_wait ADD execution_id bigint NULL;
GO
ALTER TABLE dbo.flow_event_wait ADD wait_kind nvarchar(20) DEFAULT('EVENT') NULL;
GO
CREATE NONCLUSTERED INDEX idx_event_wait_ins_exec ON dbo.flow_event_wait (instance_id ASC, execution_id ASC, status ASC);
GO

-- ---- 4. 新增流程执行作用域表 ----
CREATE TABLE dbo.flow_execution (
    id bigint NOT NULL,
    instance_id bigint NOT NULL,
    parent_execution_id bigint NULL,
    owner_task_id bigint NULL,
    node_code nvarchar(100) NULL,
    execution_type nvarchar(20) NOT NULL,
    status nvarchar(20) NOT NULL,
    active_count int DEFAULT(1) NOT NULL,
    version int DEFAULT(0) NOT NULL,
    create_time datetime2(7) NULL,
    update_time datetime2(7) NULL,
    del_flag nchar(1) DEFAULT('0') NULL,
    tenant_id nvarchar(40) NULL,
    CONSTRAINT PK_flow_execution PRIMARY KEY CLUSTERED (id)
);
GO
CREATE UNIQUE NONCLUSTERED INDEX uk_flow_exec_owner_task ON dbo.flow_execution (owner_task_id ASC)
    WHERE owner_task_id IS NOT NULL;
GO
CREATE NONCLUSTERED INDEX idx_flow_exec_ins ON dbo.flow_execution (instance_id ASC, status ASC);
GO
CREATE NONCLUSTERED INDEX idx_flow_exec_parent ON dbo.flow_execution (parent_execution_id ASC);
GO

EXEC sp_addextendedproperty 'MS_Description', N'流程执行作用域表', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution';
EXEC sp_addextendedproperty 'MS_Description', N'主键id', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'id';
EXEC sp_addextendedproperty 'MS_Description', N'所属流程实例id', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'instance_id';
EXEC sp_addextendedproperty 'MS_Description', N'父执行作用域id（根作用域为空）', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'parent_execution_id';
EXEC sp_addextendedproperty 'MS_Description', N'创建本次内置子流程调用的父容器等待任务id（根作用域为空，非空唯一）', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'owner_task_id';
EXEC sp_addextendedproperty 'MS_Description', N'创建该作用域的内置子流程容器节点编码（根作用域为空）', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'node_code';
EXEC sp_addextendedproperty 'MS_Description', N'作用域类型（ROOT根作用域 EMBEDDED内置子流程作用域）', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'execution_type';
EXEC sp_addextendedproperty 'MS_Description', N'作用域状态（ACTIVE RECONFIGURING COMPLETING COMPLETED CANCELLED ERROR）', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'status';
EXEC sp_addextendedproperty 'MS_Description', N'当前作用域活动业务路径持有数', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'active_count';
EXEC sp_addextendedproperty 'MS_Description', N'乐观锁版本号', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'version';
EXEC sp_addextendedproperty 'MS_Description', N'创建时间', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'create_time';
EXEC sp_addextendedproperty 'MS_Description', N'更新时间', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'update_time';
EXEC sp_addextendedproperty 'MS_Description', N'删除标志', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'del_flag';
EXEC sp_addextendedproperty 'MS_Description', N'租户id', 'SCHEMA', N'dbo', 'TABLE', N'flow_execution', 'COLUMN', N'tenant_id';
GO

-- ============================================================
-- 回滚（仅在所有预检结果均为 0 时执行）：
--   SELECT COUNT(1) FROM dbo.flow_execution WHERE status NOT IN ('COMPLETED','CANCELLED','ERROR');
--   SELECT COUNT(1) FROM dbo.flow_task WHERE execution_id IS NOT NULL;
--   SELECT COUNT(1) FROM dbo.flow_event_wait WHERE execution_id IS NOT NULL AND status IN ('WAITING','RETRY','RUNNING','DEAD');
--   DROP TABLE dbo.flow_execution;
--   DROP INDEX idx_event_wait_ins_exec ON dbo.flow_event_wait;
--   ALTER TABLE dbo.flow_event_wait DROP COLUMN wait_kind, execution_id;
--   DROP INDEX idx_flow_his_task_ins_exec ON dbo.flow_his_task;
--   ALTER TABLE dbo.flow_his_task DROP COLUMN execution_id;
--   DROP INDEX idx_flow_task_ins_exec ON dbo.flow_task;
--   ALTER TABLE dbo.flow_task DROP COLUMN execution_id;
--   ALTER TABLE dbo.flow_node DROP COLUMN scope_node_code;
-- ============================================================
