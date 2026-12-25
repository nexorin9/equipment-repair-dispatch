package org.chaosforge.repair.flowcore;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 两层变量作用域：流程级 + 活动级。越界读写显式抛错，不静默当空值。
 */
public final class VariableScope {

    /** 实例启动时约定写入的变量键集合。 */
    public static final Set<String> START_KEYS = Set.of(
            "asset_code", "dept_code", "raw_text", "fault_card", "priority", "reported_at", "assignee");

    private final Map<String, Object> processVars = new LinkedHashMap<>();
    private final Map<String, Object> activityVars = new LinkedHashMap<>();
    private final Set<String> permitted = new LinkedHashSet<>(START_KEYS);

    public void permit(String key) {
        permitted.add(key);
    }

    public void putProcess(String key, Object value) {
        check(key);
        processVars.put(key, value);
    }

    public void putActivity(String key, Object value) {
        check(key);
        activityVars.put(key, value);
    }

    /** 活动级优先，便于节点覆盖流程级变量而不改原值。 */
    public Object get(String key) {
        check(key);
        if (activityVars.containsKey(key)) {
            return activityVars.get(key);
        }
        if (processVars.containsKey(key)) {
            return processVars.get(key);
        }
        throw new ScopeException("变量缺失：" + key + "（未定义于流程级或活动级作用域）");
    }

    public boolean has(String key) {
        return activityVars.containsKey(key) || processVars.containsKey(key);
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>(processVars);
        out.putAll(activityVars);
        return out;
    }

    private void check(String key) {
        if (!permitted.contains(key)) {
            throw new ScopeException("变量越界：" + key + " 不在允许的作用域键集合中");
        }
    }

    public static final class ScopeException extends RuntimeException {
        public ScopeException(String message) {
            super(message);
        }
    }
}
