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
package org.dromara.warm.flow.core;

import org.dromara.warm.flow.core.config.WarmFlow;
import org.dromara.warm.flow.core.entity.*;
import org.dromara.warm.flow.core.invoker.FrameInvoker;
import org.dromara.warm.flow.core.json.JsonConvert;
import org.dromara.warm.flow.core.service.*;
import org.dromara.warm.flow.core.service.event.EventPublisher;
import org.dromara.warm.flow.core.service.task.AutoNodeExecutor;
import org.dromara.warm.flow.core.spi.*;
import org.dromara.warm.flow.core.spi.impl.DefaultStatusMapper;
import org.dromara.warm.flow.core.tx.FlowMutationExecutor;
import org.dromara.warm.flow.core.utils.ObjectUtil;
import org.dromara.warm.flow.core.workflow.WorkflowService;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 流程引擎
 *
 * @author warm
 */
public class FlowEngine {

    private static Supplier<Definition> defSupplier;
    private static Supplier<Node> nodeSupplier;
    private static Supplier<Skip> skipSupplier;
    private static Supplier<Instance> insSupplier;
    private static Supplier<Task> taskSupplier;
    private static Supplier<HisTask> hisTaskSupplier;
    private static Supplier<User> userSupplier;
    private static Supplier<Form> formSupplier;

    private static Supplier<EventWait> eventWaitSupplier;
    private static Supplier<ExecutionScope> executionScopeSupplier;

    private static volatile FlowMutationExecutor mutationExecutor = FlowMutationExecutor.DIRECT;

    private static WarmFlow flowConfig;

    private static DataFillHandler dataFillHandler;

    private static TenantHandler tenantHandler;

    private static PermissionHandler permissionHandler;

    private static GlobalListener globalListener;

    /**
     * 状态映射器：实例 / 任务 / 协作三维语义 → 宿主编码，默认与内置编码一致。
     */
    private static StatusMapper statusMapper = new DefaultStatusMapper();

    /**
     * JSON 转换器 SPI 实例，由 {@link WarmFlow#spiLoad()} 装配。
     */
    public static JsonConvert jsonConvert;

    /**
     * 自动节点执行器列表。
     */
    private static List<AutoNodeExecutor> autoNodeExecutors = new ArrayList<>();

    /**
     * 设置自动节点执行器列表。
     *
     * @param executors 执行器列表
     */
    public static void setAutoNodeExecutors(List<AutoNodeExecutor> executors) {
        autoNodeExecutors = executors == null ? new ArrayList<>() : executors;
    }

    /**
     * 获取自动节点执行器列表。
     *
     * @return 执行器列表
     */
    public static List<AutoNodeExecutor> autoNodeExecutors() {
        return autoNodeExecutors;
    }

    /**
     * 获取流程定义服务。
     *
     * @return 流程定义服务
     */
    public static DefService defService() {
        return FrameInvoker.getBean(DefService.class);
    }

    /**
     * 获取流程节点服务。
     *
     * @return 流程节点服务
     */
    public static NodeService nodeService() {
        return FrameInvoker.getBean(NodeService.class);
    }

    /**
     * 获取节点跳转服务。
     *
     * @return 节点跳转服务
     */
    public static SkipService skipService() {
        return FrameInvoker.getBean(SkipService.class);
    }

    /**
     * 获取流程实例服务。
     *
     * @return 流程实例服务
     */
    public static InsService insService() {
        return FrameInvoker.getBean(InsService.class);
    }

    /**
     * 获取待办任务服务。
     *
     * @return 待办任务服务
     */
    public static TaskService taskService() {
        return FrameInvoker.getBean(TaskService.class);
    }

    /**
     * 获取历史任务服务。
     *
     * @return 历史任务服务
     */
    public static HisTaskService hisTaskService() {
        return FrameInvoker.getBean(HisTaskService.class);
    }

    /**
     * 获取流程用户服务。
     *
     * @return 流程用户服务
     */
    public static UserService userService() {
        return FrameInvoker.getBean(UserService.class);
    }

    /**
     * 获取流程表单服务。
     *
     * @return 流程表单服务
     */
    public static FormService formService() {
        return FrameInvoker.getBean(FormService.class);
    }

    /**
     * 获取流程图元数据服务。
     *
     * @return 流程图元数据服务
     */
    public static ChartService chartService() {
        return FrameInvoker.getBean(ChartService.class);
    }

    /**
     * 获取事件等待记录服务。
     *
     * @return 事件等待记录服务
     */
    public static EventWaitService eventWaitService() {
        return FrameInvoker.getBean(EventWaitService.class);
    }

    /**
     * 获取流程执行作用域服务。
     *
     * @return 流程执行作用域服务
     */
    public static ExecutionScopeService executionScopeService() {
        return FrameInvoker.getBean(ExecutionScopeService.class);
    }

    /**
     * 获取宿主注册的消息发布器，未注册时返回 {@code null}。
     *
     * @return 消息发布器
     */
    public static EventPublisher eventPublisher() {
        return FrameInvoker.getBean(EventPublisher.class);
    }

    /**
     * 获取流程操作统一门面。
     *
     * @return 流程操作服务
     */
    public static WorkflowService workflow() {
        return FrameInvoker.getBean(WorkflowService.class);
    }

    /**
     * 注册流程定义实体工厂。
     *
     * @param supplier 流程定义实体供应器
     */
    public static void setNewDef(Supplier<Definition> supplier) {
        FlowEngine.defSupplier = supplier;
    }

    /**
     * 创建流程定义实体。
     *
     * @return 流程定义实体
     */
    public static Definition newDef() {
        return defSupplier.get();
    }

    /**
     * 注册流程节点实体工厂。
     *
     * @param supplier 流程节点实体供应器
     */
    public static void setNewNode(Supplier<Node> supplier) {
        FlowEngine.nodeSupplier = supplier;
    }

    /**
     * 创建流程节点实体。
     *
     * @return 流程节点实体
     */
    public static Node newNode() {
        return nodeSupplier.get();
    }

    /**
     * 注册节点跳转实体工厂。
     *
     * @param supplier 节点跳转实体供应器
     */
    public static void setNewSkip(Supplier<Skip> supplier) {
        FlowEngine.skipSupplier = supplier;
    }

    /**
     * 创建节点跳转实体。
     *
     * @return 节点跳转实体
     */
    public static Skip newSkip() {
        return skipSupplier.get();
    }

    /**
     * 注册流程实例实体工厂。
     *
     * @param supplier 流程实例实体供应器
     */
    public static void setNewIns(Supplier<Instance> supplier) {
        FlowEngine.insSupplier = supplier;
    }

    /**
     * 创建流程实例实体。
     *
     * @return 流程实例实体
     */
    public static Instance newIns() {
        return insSupplier.get();
    }

    /**
     * 注册待办任务实体工厂。
     *
     * @param supplier 待办任务实体供应器
     */
    public static void setNewTask(Supplier<Task> supplier) {
        FlowEngine.taskSupplier = supplier;
    }

    /**
     * 创建待办任务实体。
     *
     * @return 待办任务实体
     */
    public static Task newTask() {
        return taskSupplier.get();
    }

    /**
     * 注册历史任务实体工厂。
     *
     * @param supplier 历史任务实体供应器
     */
    public static void setNewHisTask(Supplier<HisTask> supplier) {
        FlowEngine.hisTaskSupplier = supplier;
    }

    /**
     * 创建历史任务实体。
     *
     * @return 历史任务实体
     */
    public static HisTask newHisTask() {
        return hisTaskSupplier.get();
    }

    /**
     * 注册流程用户实体工厂。
     *
     * @param supplier 流程用户实体供应器
     */
    public static void setNewUser(Supplier<User> supplier) {
        FlowEngine.userSupplier = supplier;
    }

    /**
     * 创建流程用户实体。
     *
     * @return 流程用户实体
     */
    public static User newUser() {
        return userSupplier.get();
    }

    /**
     * 注册流程表单实体工厂。
     *
     * @param supplier 流程表单实体供应器
     */
    public static void setNewForm(Supplier<Form> supplier) {
        FlowEngine.formSupplier = supplier;
    }

    /**
     * 创建流程表单实体。
     *
     * @return 流程表单实体
     */
    public static Form newForm() {
        return formSupplier.get();
    }

    /**
     * 注册事件等待记录实体工厂。
     *
     * @param supplier 事件等待记录实体供应器
     */
    public static void setNewEventWait(Supplier<EventWait> supplier) {
        FlowEngine.eventWaitSupplier = supplier;
    }

    /**
     * 创建事件等待记录实体。
     *
     * @return 事件等待记录实体
     */
    public static EventWait newEventWait() {
        return eventWaitSupplier.get();
    }

    /**
     * 注册执行作用域实体工厂。
     *
     * @param supplier 执行作用域实体供应器
     */
    public static void setNewExecutionScope(Supplier<ExecutionScope> supplier) {
        FlowEngine.executionScopeSupplier = supplier;
    }

    /**
     * 创建执行作用域实体。
     *
     * @return 执行作用域实体
     */
    public static ExecutionScope newExecutionScope() {
        return executionScopeSupplier.get();
    }

    /**
     * 获取统一流程变更事务执行器；未由 starter 显式注册时返回直通实现 {@link FlowMutationExecutor#DIRECT}。
     *
     * @return 流程变更事务执行器
     */
    public static FlowMutationExecutor mutationExecutor() {
        FlowMutationExecutor current = mutationExecutor;
        if (current != null && current != FlowMutationExecutor.DIRECT) {
            return current;
        }
        FlowMutationExecutor bean = FrameInvoker.getBean(FlowMutationExecutor.class);
        return bean != null ? bean : FlowMutationExecutor.DIRECT;
    }

    /**
     * 设置统一流程变更事务执行器；传 {@code null} 时恢复为 {@link FlowMutationExecutor#DIRECT}。
     *
     * @param executor 事务执行器
     */
    public static void setMutationExecutor(FlowMutationExecutor executor) {
        FlowEngine.mutationExecutor = executor == null ? FlowMutationExecutor.DIRECT : executor;
    }

    /**
     * 获取引擎配置。
     *
     * @return 引擎配置
     */
    public static WarmFlow getFlowConfig() {
        return FlowEngine.flowConfig;
    }

    /**
     * 设置引擎配置。
     *
     * @param flowConfig 引擎配置
     */
    public static void setFlowConfig(WarmFlow flowConfig) {
        FlowEngine.flowConfig = flowConfig;
    }

    /**
     * 初始化数据填充处理器：从容器获取 Bean，未注册时使用默认实现。
     */
    public static void initDataFillHandler() {
        dataFillHandler = initBean(DataFillHandler.class, () -> new DataFillHandler() {
        });
    }

    /**
     * 初始化租户处理器：从容器获取 Bean，未注册时为空（单租户）。
     */
    public static void initTenantHandler() {
        tenantHandler = initBean(TenantHandler.class, null);
    }

    /**
     * 初始化办理人权限处理器：从容器获取 Bean，未注册时为空（不校验权限）。
     */
    public static void initPermissionHandler() {
        permissionHandler = initBean(PermissionHandler.class, null);
    }

    /**
     * 初始化全局监听器：从容器（Spring Bean / 测试挂具注册表）获取实现。
     * 全局监听器按 SPI/Bean 方式注册，业务方实现 GlobalListener 接口并交给容器管理即可，不再支持类路径配置。
     */
    public static void initGlobalListener() {
        globalListener = FrameInvoker.getBean(GlobalListener.class);
    }

    /**
     * 初始化状态映射器：从容器获取 Bean，未注册时使用默认实现。
     */
    public static void initStatusMapper() {
        statusMapper = initBean(StatusMapper.class, DefaultStatusMapper::new);
    }

    /**
     * 设置状态映射器，传空时回退默认实现。
     *
     * @param mapper 状态映射器
     */
    public static void setStatusMapper(StatusMapper mapper) {
        statusMapper = mapper == null ? new DefaultStatusMapper() : mapper;
    }

    /**
     * 获取状态映射器。
     *
     * @return 状态映射器
     */
    public static StatusMapper statusMapper() {
        return statusMapper;
    }

    /**
     * 获取填充类
     *
     * @return 数据填充处理器
     */
    public static DataFillHandler dataFillHandler() {
        return dataFillHandler;
    }

    /**
     * 获取办理人权限处理器。
     *
     * @return 办理人权限处理器
     */
    public static PermissionHandler permissionHandler() {
        return permissionHandler;
    }

    /**
     * 获取租户数据
     *
     * @return 租户处理器
     */
    public static TenantHandler tenantHandler() {
        return tenantHandler;
    }

    /**
     * 获取全局监听器
     *
     * @return 全局监听器
     */
    public static GlobalListener globalListener() {
        return globalListener;
    }

    /**
     * 获取数据库类型
     *
     * @return 数据库类型
     */
    public static String dataSourceType() {
        return flowConfig.getDataSourceType();
    }

    /**
     * 获取对象：候选对象非空时直接返回，否则从 {@link FrameInvoker} 注册表解析。
     *
     * @param t      候选对象
     * @param tClass 目标类型
     * @param <T>    对象类型
     * @return 候选对象或注册表实例
     */
    public static <T> T getObj(T t, Class<T> tClass) {
        if (ObjectUtil.isNotNull(t)) {
            return t;
        }
        t = FrameInvoker.getBean(tClass);
        return t;
    }

    /**
     * 初始化处理器：从容器（Spring Bean / 测试挂具注册表）按类型获取 Bean，
     * 容器中未注册时使用 supplier 提供的默认实现。
     *
     * @param tClazz   Bean 的接口类型
     * @param supplier 容器无 Bean 时的默认实现，可为 null
     * @param <T>      Bean 类型
     * @return Bean；均未提供时返回 null
     */
    private static <T> T initBean(Class<T> tClazz, Supplier<T> supplier) {
        T handler = FrameInvoker.getBean(tClazz);
        if (handler == null && supplier != null) {
            handler = supplier.get();
        }
        return handler;
    }

}
