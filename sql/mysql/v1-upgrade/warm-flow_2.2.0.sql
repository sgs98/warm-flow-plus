-- ============================================================
-- Warm-Flow-Plus 2.2.0 MySQL 增量升级脚本
-- 适用：从 2.1.2 / 2.1.3 升级到 2.2.0（内置子流程 Embedded Sub-Process 存储底座）。
-- 影响范围：
--   1. 新增 flow_execution（执行作用域树）；
--   2. flow_node 新增 scope_node_code；flow_task / flow_his_task 新增 execution_id；
--   3. flow_event_wait 新增 execution_id、wait_kind 与 (instance_id, execution_id, status) 索引。
-- 兼容性：
--   - 所有新增列均可空，存量数据不执行破坏性回填；旧实例 execution_id 为 NULL 按隐式根作用域运行。
--   - 子流程默认开启，升级后无需额外配置启用开关。
-- ============================================================

-- ---- 1. 流程节点表：内置子流程成员作用域 ----
ALTER TABLE `flow_node`
    ADD COLUMN `scope_node_code` varchar(100) DEFAULT NULL COMMENT '直接所属的内置子流程容器节点编码（根流程节点为空）' AFTER `interrupting`;

-- ---- 2. 待办任务表与历史任务表：所属执行作用域 ----
ALTER TABLE `flow_task`
    ADD COLUMN `execution_id` bigint DEFAULT NULL COMMENT '所属执行作用域id（flow_execution.id）' AFTER `form_path`,
    ADD KEY `idx_flow_task_ins_exec` (`instance_id`, `execution_id`) USING BTREE;

ALTER TABLE `flow_his_task`
    ADD COLUMN `execution_id` bigint(20) DEFAULT NULL COMMENT '所属执行作用域id（flow_execution.id）' AFTER `node_config`,
    ADD KEY `idx_flow_his_task_ins_exec` (`instance_id`, `execution_id`) USING BTREE;

-- ---- 3. 事件等待表：按执行作用域隔离等待记录 ----
ALTER TABLE `flow_event_wait`
    ADD COLUMN `execution_id` bigint DEFAULT NULL COMMENT '所属执行作用域id（flow_execution.id）' AFTER `instance_id`,
    ADD COLUMN `wait_kind` varchar(20) DEFAULT 'EVENT' COMMENT '等待分类（EVENT事件等待，空值兼容为EVENT）' AFTER `node_code`,
    ADD KEY `idx_event_wait_ins_exec` (`instance_id`, `execution_id`, `status`) USING BTREE;

-- ---- 4. 新增流程执行作用域表 ----
CREATE TABLE `flow_execution`
(
    `id`                  bigint       NOT NULL COMMENT '主键id',
    `instance_id`         bigint       NOT NULL COMMENT '所属流程实例id',
    `parent_execution_id` bigint       DEFAULT NULL COMMENT '父执行作用域id（根作用域为空）',
    `owner_task_id`       bigint       DEFAULT NULL COMMENT '创建本次内置子流程调用的父容器等待任务id（根作用域为空，非空唯一）',
    `node_code`           varchar(100) DEFAULT NULL COMMENT '创建该作用域的内置子流程容器节点编码（根作用域为空）',
    `execution_type`      varchar(20)  NOT NULL COMMENT '作用域类型（ROOT根作用域 EMBEDDED内置子流程作用域）',
    `status`              varchar(20)  NOT NULL COMMENT '作用域状态（ACTIVE RECONFIGURING COMPLETING COMPLETED CANCELLED ERROR）',
    `active_count`        int          NOT NULL DEFAULT '1' COMMENT '当前作用域活动业务路径持有数',
    `version`             int          NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
    `create_time`         datetime     DEFAULT NULL COMMENT '创建时间',
    `update_time`         datetime     DEFAULT NULL COMMENT '更新时间',
    `del_flag`            char(1)      DEFAULT '0' COMMENT '删除标志',
    `tenant_id`           varchar(40)  DEFAULT NULL COMMENT '租户id',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE KEY `uk_flow_exec_owner_task` (`owner_task_id`) USING BTREE,
    KEY `idx_flow_exec_ins` (`instance_id`, `status`) USING BTREE,
    KEY `idx_flow_exec_parent` (`parent_execution_id`) USING BTREE
) ENGINE = InnoDB COMMENT ='流程执行作用域表';

-- ============================================================
-- 回滚说明（仅在所有预检结果均为 0 时执行；任一非 0 都禁止回滚）
--   1. 不得存在任何非终态执行作用域（包括没有 EMBEDDED 子流程的活动 ROOT 流程）：
--      SELECT COUNT(1) FROM `flow_execution`
--      WHERE `status` NOT IN ('COMPLETED', 'CANCELLED', 'ERROR');
--   2. 不得存在仍绑定执行作用域的活动待办：
--      SELECT COUNT(1) FROM `flow_task` WHERE `execution_id` IS NOT NULL;
--   3. 不得存在仍绑定执行作用域的活动事件等待（DEAD 等待也会阻塞路径）：
--      SELECT COUNT(1) FROM `flow_event_wait`
--      WHERE `execution_id` IS NOT NULL AND `status` IN ('WAITING', 'RETRY', 'RUNNING', 'DEAD');
-- MySQL 回滚：
--   DROP TABLE IF EXISTS `flow_execution`;
--   ALTER TABLE `flow_event_wait`
--       DROP INDEX `idx_event_wait_ins_exec`,
--       DROP COLUMN `wait_kind`,
--       DROP COLUMN `execution_id`;
--   ALTER TABLE `flow_his_task` DROP INDEX `idx_flow_his_task_ins_exec`, DROP COLUMN `execution_id`;
--   ALTER TABLE `flow_task` DROP INDEX `idx_flow_task_ins_exec`, DROP COLUMN `execution_id`;
--   ALTER TABLE `flow_node` DROP COLUMN `scope_node_code`;
-- ============================================================

-- ============================================================
-- 其它数据库方言：已拆分为可执行脚本 sql/oracle/v1-upgrade/warm-flow_2.2.0.sql、
-- sql/postgresql/v1-upgrade/warm-flow_2.2.0.sql、sql/sqlserver/v1-upgrade/warm-flow_2.2.0.sql；
-- 以下保留同内容注释摘要，便于单文件审阅。
--
-- ---- Oracle ----
-- ALTER TABLE FLOW_NODE ADD (SCOPE_NODE_CODE VARCHAR2(100));
-- COMMENT ON COLUMN FLOW_NODE.SCOPE_NODE_CODE IS '直接所属的内置子流程容器节点编码（根流程节点为空）';
-- ALTER TABLE FLOW_TASK ADD (EXECUTION_ID NUMBER(20));
-- COMMENT ON COLUMN FLOW_TASK.EXECUTION_ID IS '所属执行作用域id（flow_execution.id）';
-- CREATE INDEX IDX_FLOW_TASK_INS_EXEC ON FLOW_TASK (INSTANCE_ID, EXECUTION_ID);
-- ALTER TABLE FLOW_HIS_TASK ADD (EXECUTION_ID NUMBER(20));
-- COMMENT ON COLUMN FLOW_HIS_TASK.EXECUTION_ID IS '所属执行作用域id（flow_execution.id）';
-- CREATE INDEX IDX_FLOW_HIS_TASK_INS_EXEC ON FLOW_HIS_TASK (INSTANCE_ID, EXECUTION_ID);
-- ALTER TABLE FLOW_EVENT_WAIT ADD (EXECUTION_ID NUMBER(20), WAIT_KIND VARCHAR2(20) DEFAULT 'EVENT');
-- COMMENT ON COLUMN FLOW_EVENT_WAIT.EXECUTION_ID IS '所属执行作用域id（flow_execution.id）';
-- COMMENT ON COLUMN FLOW_EVENT_WAIT.WAIT_KIND IS '等待分类（EVENT事件等待，空值兼容为EVENT）';
-- CREATE INDEX IDX_EVENT_WAIT_INS_EXEC ON FLOW_EVENT_WAIT (INSTANCE_ID, EXECUTION_ID, STATUS);
-- CREATE TABLE FLOW_EXECUTION (
--     ID NUMBER(20) NOT NULL, INSTANCE_ID NUMBER(20) NOT NULL,
--     PARENT_EXECUTION_ID NUMBER(20), OWNER_TASK_ID NUMBER(20), NODE_CODE VARCHAR2(100),
--     EXECUTION_TYPE VARCHAR2(20) NOT NULL, STATUS VARCHAR2(20) NOT NULL,
--     ACTIVE_COUNT NUMBER(10) DEFAULT 1 NOT NULL, VERSION NUMBER(10) DEFAULT 0 NOT NULL,
--     CREATE_TIME DATE, UPDATE_TIME DATE, DEL_FLAG VARCHAR2(1) DEFAULT '0', TENANT_ID VARCHAR2(40));
-- ALTER TABLE FLOW_EXECUTION ADD CONSTRAINT PK_FLOW_EXECUTION PRIMARY KEY (ID);
-- CREATE UNIQUE INDEX UK_FLOW_EXEC_OWNER_TASK ON FLOW_EXECUTION (OWNER_TASK_ID);
-- CREATE INDEX IDX_FLOW_EXEC_INS ON FLOW_EXECUTION (INSTANCE_ID, STATUS);
-- CREATE INDEX IDX_FLOW_EXEC_PARENT ON FLOW_EXECUTION (PARENT_EXECUTION_ID);
--
-- ---- PostgreSQL ----
-- ALTER TABLE flow_node ADD COLUMN scope_node_code varchar(100) NULL;
-- COMMENT ON COLUMN flow_node.scope_node_code IS '直接所属的内置子流程容器节点编码（根流程节点为空）';
-- ALTER TABLE flow_task ADD COLUMN execution_id int8 NULL;
-- COMMENT ON COLUMN flow_task.execution_id IS '所属执行作用域id（flow_execution.id）';
-- CREATE INDEX idx_flow_task_ins_exec ON flow_task USING btree (instance_id, execution_id);
-- ALTER TABLE flow_his_task ADD COLUMN execution_id int8 NULL;
-- COMMENT ON COLUMN flow_his_task.execution_id IS '所属执行作用域id（flow_execution.id）';
-- CREATE INDEX idx_flow_his_task_ins_exec ON flow_his_task USING btree (instance_id, execution_id);
-- ALTER TABLE flow_event_wait ADD COLUMN execution_id int8 NULL;
-- ALTER TABLE flow_event_wait ADD COLUMN wait_kind varchar(20) NULL DEFAULT 'EVENT'::character varying;
-- COMMENT ON COLUMN flow_event_wait.execution_id IS '所属执行作用域id（flow_execution.id）';
-- COMMENT ON COLUMN flow_event_wait.wait_kind IS '等待分类（EVENT事件等待，空值兼容为EVENT）';
-- CREATE INDEX idx_event_wait_ins_exec ON flow_event_wait USING btree (instance_id, execution_id, status);
-- CREATE TABLE flow_execution (
--     id int8 NOT NULL, instance_id int8 NOT NULL, parent_execution_id int8 NULL,
--     owner_task_id int8 NULL, node_code varchar(100) NULL,
--     execution_type varchar(20) NOT NULL, status varchar(20) NOT NULL,
--     active_count int4 NOT NULL DEFAULT 1, "version" int4 NOT NULL DEFAULT 0,
--     create_time timestamp NULL, update_time timestamp NULL,
--     del_flag bpchar(1) NULL DEFAULT '0'::character varying, tenant_id varchar(40) NULL,
--     CONSTRAINT flow_execution_pkey PRIMARY KEY (id));
-- CREATE UNIQUE INDEX uk_flow_exec_owner_task ON flow_execution USING btree (owner_task_id)
--     WHERE owner_task_id IS NOT NULL;
-- CREATE INDEX idx_flow_exec_ins ON flow_execution USING btree (instance_id, status);
-- CREATE INDEX idx_flow_exec_parent ON flow_execution USING btree (parent_execution_id);
--
-- ---- SQL Server ----
-- ALTER TABLE flow_node ADD scope_node_code nvarchar(100) NULL;
-- ALTER TABLE flow_task ADD execution_id bigint NULL;
-- CREATE NONCLUSTERED INDEX idx_flow_task_ins_exec ON flow_task (instance_id ASC, execution_id ASC);
-- ALTER TABLE flow_his_task ADD execution_id bigint NULL;
-- CREATE NONCLUSTERED INDEX idx_flow_his_task_ins_exec ON flow_his_task (instance_id ASC, execution_id ASC);
-- ALTER TABLE flow_event_wait ADD execution_id bigint NULL;
-- ALTER TABLE flow_event_wait ADD wait_kind nvarchar(20) DEFAULT('EVENT') NULL;
-- CREATE NONCLUSTERED INDEX idx_event_wait_ins_exec ON flow_event_wait (instance_id ASC, execution_id ASC, status ASC);
-- CREATE TABLE flow_execution (
--     id bigint NOT NULL, instance_id bigint NOT NULL, parent_execution_id bigint NULL,
--     owner_task_id bigint NULL, node_code nvarchar(100) NULL,
--     execution_type nvarchar(20) NOT NULL, status nvarchar(20) NOT NULL,
--     active_count int DEFAULT(1) NOT NULL, version int DEFAULT(0) NOT NULL,
--     create_time datetime2(7) NULL, update_time datetime2(7) NULL,
--     del_flag nchar(1) DEFAULT('0') NULL, tenant_id nvarchar(40) NULL,
--     CONSTRAINT PK_flow_execution PRIMARY KEY CLUSTERED (id));
-- CREATE UNIQUE NONCLUSTERED INDEX uk_flow_exec_owner_task ON flow_execution (owner_task_id ASC)
--     WHERE owner_task_id IS NOT NULL;
-- CREATE NONCLUSTERED INDEX idx_flow_exec_ins ON flow_execution (instance_id ASC, status ASC);
-- CREATE NONCLUSTERED INDEX idx_flow_exec_parent ON flow_execution (parent_execution_id ASC);
--
-- 各库回滚均按与 MySQL 相同的预检条件确认无活动作用域与活动待办后执行反向 DDL。
