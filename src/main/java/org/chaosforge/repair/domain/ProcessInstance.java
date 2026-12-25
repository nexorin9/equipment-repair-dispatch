package org.chaosforge.repair.domain;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 流程实例：businessKey 绑定 repair_no；同一 businessKey 重复启动只返回既有实例。
 */
public record ProcessInstance(
        String processInstanceId,
        String processDefinitionKey,
        String businessKey,
        String specVersion,
        State state,
        boolean suspended,
        int duplicateStarts,
        Map<String, Object> variables,
        String createdAt) {

    public ProcessInstance withState(State next) {
        return new ProcessInstance(processInstanceId, processDefinitionKey, businessKey, specVersion,
                next, suspended, duplicateStarts, variables, createdAt);
    }

    public static ProcessInstance create(String id, String key, String businessKey, String specVersion,
                                         Map<String, Object> variables) {
        return new ProcessInstance(id, key, businessKey, specVersion, State.DISPATCHED, false, 0,
                variables, LocalDateTime.now().toString());
    }
}
