package org.dromara.warm.flow.core.service.impl;

import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.exception.FlowException;
import org.dromara.warm.flow.core.service.task.RejectConfig;
import org.dromara.warm.flow.core.utils.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 驳回直返的一次性运行关联，存放于实例流程变量的引擎保留键中。
 * <p>
 * 兼容升级：旧单对象结构继续作为隐式根 scope（{@code executionId == null}）读取；
 * 存在真实 {@code executionId} 时以十进制字符串分槽存储于
 * {@code _wf_reject_return.scopes[executionId]}，单个 executionId 内仍最多一条直返关联。
 *
 * @author may
 */
final class RejectReturnRuntime {

    private static final String SCOPES_KEY = "scopes";

    private RejectReturnRuntime() {
    }

    record ReturnIntent(Long taskId, Long sourceTaskId, String returnNodeCode) {
    }

    static String configForNode(String defJson, String nodeCode) {
        return RejectConfig.configForNode(defJson, nodeCode);
    }

    static Optional<ReturnIntent> find(Instance instance, String nodeCode, Long taskId) {
        return find(instance, null, nodeCode, taskId);
    }

    static Optional<ReturnIntent> find(Instance instance, Long executionId, String nodeCode, Long taskId) {
        Map<String, Object> runtime = runtime(instance);
        if (runtime == null) {
            return Optional.empty();
        }
        if (executionId == null) {
            if (!hasLegacyFields(runtime)) {
                return Optional.empty();
            }
            validateFields(runtime);
            return match(runtime, nodeCode, taskId);
        }
        Map<String, Object> slot = scopeSlot(runtime, executionId, false);
        if (slot == null) {
            return Optional.empty();
        }
        validateFields(slot);
        return match(slot, nodeCode, taskId);
    }

    private static Optional<ReturnIntent> match(Map<String, Object> data, String nodeCode, Long taskId) {
        Long storedTask = decimalId(data.get("taskId"), "taskId");
        Long sourceTask = decimalId(data.get("sourceTaskId"), "sourceTaskId");
        String returnNode = (String) data.get("returnNodeCode");
        String fromNode = (String) data.get("nodeCode");
        if (!fromNode.equals(nodeCode) || !storedTask.equals(taskId)) {
            return Optional.empty();
        }
        return Optional.of(new ReturnIntent(storedTask, sourceTask, returnNode));
    }

    static void put(Instance instance, String nodeCode, Long taskId, Long sourceTaskId, String returnNodeCode) {
        put(instance, null, nodeCode, taskId, sourceTaskId, returnNodeCode);
    }

    static void put(Instance instance, Long executionId, String nodeCode, Long taskId, Long sourceTaskId,
                    String returnNodeCode) {
        requireId(taskId);
        requireId(sourceTaskId);
        if (StringUtils.isEmpty(nodeCode) || StringUtils.isEmpty(returnNodeCode)
            || returnNodeCode.equals(nodeCode)) {
            throw invalid("返回节点必须为另一个人工节点");
        }
        Map<String, Object> runtime = runtime(instance);
        Map<String, Object> slot = new LinkedHashMap<>();
        slot.put("nodeCode", nodeCode);
        slot.put("taskId", taskId.toString());
        slot.put("sourceTaskId", sourceTaskId.toString());
        slot.put("returnNodeCode", returnNodeCode);
        if (executionId == null) {
            if (runtime != null && hasLegacyFields(runtime)) {
                throw invalid("首版不支持嵌套或多条返回关联");
            }
            Map<String, Object> next = runtime == null ? new LinkedHashMap<>() : new LinkedHashMap<>(runtime);
            next.putAll(slot);
            writeRoot(instance, next);
            return;
        }
        Map<String, Object> slots = new LinkedHashMap<>();
        if (runtime != null && runtime.get(SCOPES_KEY) != null) {
            slots.putAll(scopes(runtime));
        }
        String key = String.valueOf(executionId);
        if (slots.containsKey(key)) {
            throw invalid("同一执行作用域不支持嵌套或多条返回关联");
        }
        slots.put(key, slot);
        Map<String, Object> next = runtime == null ? new LinkedHashMap<>() : new LinkedHashMap<>(runtime);
        next.put(SCOPES_KEY, slots);
        writeRoot(instance, next);
    }

    static void remove(Instance instance, String nodeCode, Long taskId) {
        remove(instance, null, nodeCode, taskId);
    }

    static void remove(Instance instance, Long executionId, String nodeCode, Long taskId) {
        if (find(instance, executionId, nodeCode, taskId).isEmpty()) {
            return;
        }
        if (executionId == null) {
            Map<String, Object> runtime = runtime(instance);
            if (runtime != null) {
                Map<String, Object> next = new LinkedHashMap<>(runtime);
                next.remove("nodeCode");
                next.remove("taskId");
                next.remove("sourceTaskId");
                next.remove("returnNodeCode");
                cleanup(instance, next);
            }
            return;
        }
        Map<String, Object> runtime = runtime(instance);
        if (runtime == null) {
            return;
        }
        Map<String, Object> slots = new LinkedHashMap<>(scopes(runtime));
        slots.remove(String.valueOf(executionId));
        Map<String, Object> next = new LinkedHashMap<>(runtime);
        if (slots.isEmpty()) {
            next.remove(SCOPES_KEY);
        } else {
            next.put(SCOPES_KEY, slots);
        }
        cleanup(instance, next);
    }

    /**
     * 作用域关闭时仅清理该 executionId 对应槽位。
     */
    static void clearScope(Instance instance, Long executionId) {
        if (executionId == null) {
            return;
        }
        Map<String, Object> runtime = runtime(instance);
        if (runtime == null || runtime.get(SCOPES_KEY) == null) {
            return;
        }
        Map<String, Object> slots = new LinkedHashMap<>(scopes(runtime));
        if (slots.remove(String.valueOf(executionId)) == null) {
            return;
        }
        Map<String, Object> next = new LinkedHashMap<>(runtime);
        if (slots.isEmpty()) {
            next.remove(SCOPES_KEY);
        } else {
            next.put(SCOPES_KEY, slots);
        }
        cleanup(instance, next);
    }

    static void clear(Instance instance) {
        erase(instance);
    }

    static boolean hasPending(Instance instance) {
        Map<String, Object> runtime = runtime(instance);
        if (runtime == null) {
            return false;
        }
        if (hasLegacyFields(runtime)) {
            validateFields(runtime);
            return true;
        }
        if (runtime.get(SCOPES_KEY) != null) {
            for (Map.Entry<String, Object> entry : scopes(runtime).entrySet()) {
                decimalId(entry.getKey(), "executionId");
                if (entry.getValue() instanceof Map<?, ?> map) {
                    validateFields(stringMap(map));
                }
            }
            return true;
        }
        return false;
    }

    static boolean hasPending(Instance instance, Long executionId) {
        Map<String, Object> runtime = runtime(instance);
        if (runtime == null) {
            return false;
        }
        if (executionId == null) {
            if (hasLegacyFields(runtime)) {
                validateFields(runtime);
                return true;
            }
            return false;
        }
        Map<String, Object> slot = scopeSlot(runtime, executionId, false);
        if (slot == null) {
            return false;
        }
        validateFields(slot);
        return true;
    }

    private static boolean hasLegacyFields(Map<String, Object> runtime) {
        return runtime.containsKey("nodeCode") || runtime.containsKey("taskId")
            || runtime.containsKey("sourceTaskId") || runtime.containsKey("returnNodeCode");
    }

    private static Map<String, Object> scopeSlot(Map<String, Object> runtime, Long executionId, boolean create) {
        if (runtime.get(SCOPES_KEY) == null) {
            return null;
        }
        Object raw = scopes(runtime).get(String.valueOf(executionId));
        return raw instanceof Map<?, ?> map ? stringMap(map) : null;
    }

    private static Map<String, Object> scopes(Map<String, Object> runtime) {
        Object value = runtime.get(SCOPES_KEY);
        if (!(value instanceof Map<?, ?> map)) {
            throw invalid("scopes 必须为对象");
        }
        return stringMap(map);
    }

    private static Map<String, Object> stringMap(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((key, item) -> {
            if (!(key instanceof String text)) {
                throw invalid("运行关联键必须为字符串");
            }
            copy.put(text, item);
        });
        return copy;
    }

    private static void validateFields(Map<String, Object> runtime) {
        decimalId(runtime.get("taskId"), "taskId");
        decimalId(runtime.get("sourceTaskId"), "sourceTaskId");
        if (!(runtime.get("returnNodeCode") instanceof String returnNode) || StringUtils.isEmpty(returnNode)
            || !(runtime.get("nodeCode") instanceof String fromNode) || StringUtils.isEmpty(fromNode)) {
            throw invalid("returnNodeCode / nodeCode 必须为非空字符串");
        }
    }

    private static Map<String, Object> runtime(Instance instance) {
        if (instance == null) {
            return null;
        }
        Object value = instance.getVariableMap().get(RejectConfig.FLOW_VARIABLE_KEY);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw invalid("运行关联必须为对象");
        }
        return stringMap(map);
    }

    private static void writeRoot(Instance instance, Map<String, Object> runtime) {
        Map<String, Object> variables = new LinkedHashMap<>(instance.getVariableMap());
        variables.put(RejectConfig.FLOW_VARIABLE_KEY, runtime);
        instance.setVariable(FlowEngine.jsonConvert.objToStr(variables));
    }

    private static void cleanup(Instance instance, Map<String, Object> runtime) {
        if (runtime.isEmpty()) {
            erase(instance);
        } else {
            writeRoot(instance, runtime);
        }
    }

    private static void erase(Instance instance) {
        if (instance == null) {
            return;
        }
        Map<String, Object> variables = new LinkedHashMap<>(instance.getVariableMap());
        if (variables.remove(RejectConfig.FLOW_VARIABLE_KEY) != null) {
            instance.setVariable(FlowEngine.jsonConvert.objToStr(variables));
        }
    }

    private static Long decimalId(Object value, String field) {
        if (!(value instanceof String text) || !text.matches("[1-9][0-9]*")) {
            throw invalid(field + " 必须为十进制正整数字符串");
        }
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException e) {
            throw invalid(field + " 超出 Long 范围");
        }
    }

    private static void requireId(Long value) {
        if (value == null || value <= 0) {
            throw invalid("任务 ID 不能为空或非正数");
        }
    }

    private static FlowException invalid(String message) {
        return new FlowException("驳回直返运行关联错误: " + message);
    }
}
