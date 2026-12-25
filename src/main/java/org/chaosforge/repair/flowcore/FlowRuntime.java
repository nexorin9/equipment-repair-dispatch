package org.chaosforge.repair.flowcore;

import org.chaosforge.repair.domain.ActivityInstance;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.domain.ProcessInstance;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.store.Db;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 流程运行时门面：业务主键启动实例、两层变量作用域、活动实例等待人、状态迁移前置校验。
 * 本类不提供对外 HTTP 面；所有状态变更先判后改。
 */
public final class FlowRuntime {

    private final Db db;

    public FlowRuntime(Db db) {
        this.db = db;
    }

    /** 同一 businessKey 重复启动不产生第二实例，只累加重复次数并留事件。 */
    public ProcessInstance startInstance(String businessKey, String specVersion, Map<String, Object> variables) {
        ProcessInstance existing = db.processes.findByBusinessKey(businessKey);
        if (existing != null) {
            db.processes.incrementDuplicate(businessKey);
            db.events.append(businessKey, "wait_dispatch", "system", "DUPLICATE_START",
                    "同 businessKey 重复启动，返回既有实例 " + existing.processInstanceId());
            return db.processes.findByBusinessKey(businessKey);
        }
        Map<String, Object> vars = new LinkedHashMap<>(variables);
        for (String key : VariableScope.START_KEYS) {
            vars.putIfAbsent(key, null);
        }
        String id = "PI-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        ProcessInstance instance = ProcessInstance.create(id, "repair-flow", businessKey, specVersion, vars);
        db.processes.save(instance);
        String now = LocalDateTime.now().toString();
        db.activities.save(new ActivityInstance("AI-" + UUID.randomUUID().toString().substring(0, 12),
                id, null, "wait_dispatch", "待派单", "WAITING", "", now, null, now));
        db.events.append(businessKey, "wait_dispatch", "system", "INSTANCE_STARTED",
                "规格版本 " + specVersion + "，业务主键 " + businessKey);
        return instance;
    }

    public ProcessInstance startInstance(String businessKey, Map<String, Object> variables) {
        return startInstance(businessKey, "1.0.0", variables);
    }

    public VariableScope scope(String businessKey) {
        ProcessInstance p = require(businessKey);
        VariableScope scope = new VariableScope();
        p.variables().forEach((k, v) -> {
            scope.permit(k);
            if (v != null) {
                scope.putProcess(k, v);
            }
        });
        return scope;
    }

    public Object getVariable(String businessKey, String key) {
        return scope(businessKey).get(key);
    }

    public void setVariable(String businessKey, String key, Object value, String activityId) {
        ProcessInstance p = require(businessKey);
        VariableScope scope = scope(businessKey);
        scope.permit(key);
        Map<String, Object> vars = new LinkedHashMap<>(p.variables());
        if (activityId == null) {
            scope.putProcess(key, value);
        } else {
            scope.putActivity(key, value);
        }
        vars.putAll(scope.snapshot());
        db.processes.save(new ProcessInstance(p.processInstanceId(), p.processDefinitionKey(), p.businessKey(),
                p.specVersion(), p.state(), p.suspended(), p.duplicateStarts(), vars, p.createdAt()));
        db.events.append(businessKey, activityId == null ? "process" : activityId, "system",
                "VARIABLE_SET", key + "=" + String.valueOf(value).substring(0, Math.min(80, String.valueOf(value).length())));
    }

    public ActivityInstance getActivity(String businessKey, String nodeKey) {
        ProcessInstance p = require(businessKey);
        return db.activities.listByProcess(p.processInstanceId()).stream()
                .filter(a -> a.nodeKey().equals(nodeKey) && a.closedAt() == null)
                .findFirst().orElse(null);
    }

    public void suspend(String businessKey, String actor) {
        ProcessInstance p = require(businessKey);
        db.processes.save(new ProcessInstance(p.processInstanceId(), p.processDefinitionKey(), p.businessKey(),
                p.specVersion(), p.state(), true, p.duplicateStarts(), p.variables(), p.createdAt()));
        db.events.append(businessKey, "process", actor, "SUSPENDED", "实例挂起，变量保留可读");
    }

    public void activate(String businessKey, String actor) {
        ProcessInstance p = require(businessKey);
        db.processes.save(new ProcessInstance(p.processInstanceId(), p.processDefinitionKey(), p.businessKey(),
                p.specVersion(), p.state(), false, p.duplicateStarts(), p.variables(), p.createdAt()));
        db.events.append(businessKey, "process", actor, "ACTIVATED", "实例恢复，变量保留可读");
    }

    /** 先判后改：非法转换创建 incident、写 node_events，状态保持原值。 */
    public State transition(String businessKey, State to, String actor, String detail) {
        ProcessInstance p = require(businessKey);
        State from = p.state();
        try {
            StateGuard.transition(from, to, businessKey);
        } catch (StateGuard.IllegalTransitionException e) {
            Incident incident = Incident.create("INC-" + UUID.randomUUID().toString().substring(0, 12),
                    businessKey, currentNodeKey(p), Incident.ILLEGAL_TRANSITION, e.getMessage());
            db.incidents.save(incident);
            db.events.append(businessKey, currentNodeKey(p), actor, "ILLEGAL_TRANSITION", e.getMessage());
            throw e;
        }
        String now = LocalDateTime.now().toString();
        for (ActivityInstance a : db.activities.listByProcess(p.processInstanceId())) {
            if (a.closedAt() == null) {
                db.activities.save(new ActivityInstance(a.activityInstanceId(), a.processInstanceId(),
                        a.parentActivityInstanceId(), a.nodeKey(), a.nodeName(), "COMPLETED",
                        a.waitingUser(), a.waitingSince(), now, a.createdAt()));
            }
        }
        String nextNode = nodeKeyOf(to);
        String waitingUser = to == State.CLOSED ? "" : String.valueOf(p.variables().getOrDefault("assignee", actor));
        db.activities.save(new ActivityInstance("AI-" + UUID.randomUUID().toString().substring(0, 12),
                p.processInstanceId(), null, nextNode, to.cn(), to == State.CLOSED ? "DONE" : "WAITING",
                waitingUser, to == State.CLOSED ? null : now, to == State.CLOSED ? now : null, now));
        db.processes.save(p.withState(to));
        db.events.append(businessKey, nextNode, actor, "STATE_TRANSITION",
                (detail == null ? "" : detail + "；") + from.apiValue() + " → " + to.apiValue());
        return to;
    }

    private ProcessInstance require(String businessKey) {
        ProcessInstance p = db.processes.findByBusinessKey(businessKey);
        if (p == null) {
            throw new IllegalArgumentException("流程实例不存在：" + businessKey);
        }
        return p;
    }

    private String currentNodeKey(ProcessInstance p) {
        return db.activities.listByProcess(p.processInstanceId()).stream()
                .filter(a -> a.closedAt() == null)
                .map(ActivityInstance::nodeKey)
                .findFirst().orElse("process");
    }

    private static String nodeKeyOf(State state) {
        return switch (state) {
            case DISPATCHED -> "dispatched";
            case ACCEPTED -> "accepted";
            case IN_PROGRESS -> "in_progress";
            case AWAITING_PARTS -> "awaiting_parts";
            case OUTSOURCED -> "outsourced";
            case PENDING_VERIFICATION -> "pending_verification";
            case CLOSED -> "closed";
        };
    }
}
