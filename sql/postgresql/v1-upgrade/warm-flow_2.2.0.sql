-- ============================================================
-- Warm-Flow-Plus 2.2.0 PostgreSQL 增量升级脚本
-- 适用：从 2.1.2 / 2.1.3 升级到 2.2.0（内置子流程 Embedded Sub-Process 存储底座）。
-- 所有新增列均可空，不回填存量数据；子流程默认开启，无需额外配置启用开关。
-- ============================================================

-- ---- 1. 流程节点表：内置子流程成员作用域 ----
ALTER TABLE flow_node ADD COLUMN scope_node_code varchar(100) NULL;
COMMENT ON COLUMN flow_node.scope_node_code IS '直接所属的内置子流程容器节点编码（根流程节点为空）';

-- ---- 2. 待办任务表与历史任务表：所属执行作用域 ----
ALTER TABLE flow_task ADD COLUMN execution_id int8 NULL;
COMMENT ON COLUMN flow_task.execution_id IS '所属执行作用域id（flow_execution.id）';
CREATE INDEX idx_flow_task_ins_exec ON flow_task USING btree (instance_id, execution_id);

ALTER TABLE flow_his_task ADD COLUMN execution_id int8 NULL;
COMMENT ON COLUMN flow_his_task.execution_id IS '所属执行作用域id（flow_execution.id）';
CREATE INDEX idx_flow_his_task_ins_exec ON flow_his_task USING btree (instance_id, execution_id);

-- ---- 3. 事件等待表：按执行作用域隔离等待记录 ----
ALTER TABLE flow_event_wait ADD COLUMN execution_id int8 NULL;
ALTER TABLE flow_event_wait ADD COLUMN wait_kind varchar(20) NULL DEFAULT 'EVENT'::character varying;
COMMENT ON COLUMN flow_event_wait.execution_id IS '所属执行作用域id（flow_execution.id）';
COMMENT ON COLUMN flow_event_wait.wait_kind IS '等待分类（EVENT事件等待，空值兼容为EVENT）';
CREATE INDEX idx_event_wait_ins_exec ON flow_event_wait USING btree (instance_id, execution_id, status);

-- ---- 4. 新增流程执行作用域表 ----
CREATE TABLE flow_execution
(
    id                  int8         NOT NULL,
    instance_id         int8         NOT NULL,
    parent_execution_id int8         NULL,
    owner_task_id       int8         NULL,
    node_code           varchar(100) NULL,
    execution_type      varchar(20)  NOT NULL,
    status              varchar(20)  NOT NULL,
    active_count        int4         NOT NULL DEFAULT 1,
    "version"           int4         NOT NULL DEFAULT 0,
    create_time         timestamp    NULL,
    update_time         timestamp    NULL,
    del_flag            bpchar(1)    NULL DEFAULT '0'::character varying,
    tenant_id           varchar(40)  NULL,
    CONSTRAINT flow_execution_pkey PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_flow_exec_owner_task ON flow_execution USING btree (owner_task_id)
    WHERE owner_task_id IS NOT NULL;
CREATE INDEX idx_flow_exec_ins ON flow_execution USING btree (instance_id, status);
CREATE INDEX idx_flow_exec_parent ON flow_execution USING btree (parent_execution_id);

COMMENT ON TABLE flow_execution IS '流程执行作用域表';
COMMENT ON COLUMN flow_execution.id IS '主键id';
COMMENT ON COLUMN flow_execution.instance_id IS '所属流程实例id';
COMMENT ON COLUMN flow_execution.parent_execution_id IS '父执行作用域id（根作用域为空）';
COMMENT ON COLUMN flow_execution.owner_task_id IS '创建本次内置子流程调用的父容器等待任务id（根作用域为空，非空唯一）';
COMMENT ON COLUMN flow_execution.node_code IS '创建该作用域的内置子流程容器节点编码（根作用域为空）';
COMMENT ON COLUMN flow_execution.execution_type IS '作用域类型（ROOT根作用域 EMBEDDED内置子流程作用域）';
COMMENT ON COLUMN flow_execution.status IS '作用域状态（ACTIVE RECONFIGURING COMPLETING COMPLETED CANCELLED ERROR）';
COMMENT ON COLUMN flow_execution.active_count IS '当前作用域活动业务路径持有数';
COMMENT ON COLUMN flow_execution."version" IS '乐观锁版本号';
COMMENT ON COLUMN flow_execution.create_time IS '创建时间';
COMMENT ON COLUMN flow_execution.update_time IS '更新时间';
COMMENT ON COLUMN flow_execution.del_flag IS '删除标志';
COMMENT ON COLUMN flow_execution.tenant_id IS '租户id';

-- ============================================================
-- 回滚（仅在所有预检结果均为 0 时执行）：
--   SELECT COUNT(1) FROM flow_execution WHERE status NOT IN ('COMPLETED','CANCELLED','ERROR');
--   SELECT COUNT(1) FROM flow_task WHERE execution_id IS NOT NULL;
--   SELECT COUNT(1) FROM flow_event_wait WHERE execution_id IS NOT NULL AND status IN ('WAITING','RETRY','RUNNING','DEAD');
--   DROP TABLE flow_execution;
--   DROP INDEX idx_event_wait_ins_exec;
--   ALTER TABLE flow_event_wait DROP COLUMN wait_kind, DROP COLUMN execution_id;
--   DROP INDEX idx_flow_his_task_ins_exec;
--   ALTER TABLE flow_his_task DROP COLUMN execution_id;
--   DROP INDEX idx_flow_task_ins_exec;
--   ALTER TABLE flow_task DROP COLUMN execution_id;
--   ALTER TABLE flow_node DROP COLUMN scope_node_code;
-- ============================================================
