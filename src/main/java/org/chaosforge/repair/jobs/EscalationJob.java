package org.chaosforge.repair.jobs;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.decision.DecisionTable;
import org.chaosforge.repair.domain.ActivityInstance;
import org.chaosforge.repair.domain.DecisionResult;
import org.chaosforge.repair.domain.ProcessInstance;
import org.chaosforge.repair.store.Db;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** 升级作业：超过升级阈值时按 escalate 决策表通知主管，含资产/科室/等待时长。 */
public final class EscalationJob implements Job {

    private final Db db;
    private final AppConfig config;
    private final DecisionTable decisions;
    private final WebhookNotifier notifier;

    public EscalationJob(Db db, AppConfig config, DecisionTable decisions, WebhookNotifier notifier) {
        this.db = db;
        this.config = config;
        this.decisions = decisions;
        this.notifier = notifier;
    }

    @Override
    public String key() {
        return "escalation";
    }

    @Override
    public long intervalSeconds() {
        return config.yamlInt("jobs.pollIntervalSeconds", 30);
    }

    @Override
    public String run(String period) {
        int threshold = config.yamlInt("jobs.escalateAfterMinutes", 120);
        int sent = 0;
        for (ActivityInstance a : db.activities.listAll()) {
            ProcessInstance pi = db.processes.findById(a.processInstanceId());
            if (pi == null || !"WAITING".equalsIgnoreCase(a.nodeState())) {
                continue;
            }
            long waited = a.waitedMinutes(LocalDateTime.now());
            if (waited < threshold || !db.jobs.claim(key(), pi.businessKey(), period)) {
                continue;
            }
            Map<String, Object> vars = new LinkedHashMap<>(pi.variables());
            vars.put("wait_minutes", waited);
            DecisionResult result = decisions.evaluate("escalate", vars, pi.businessKey());
            String target = result.matched() ? String.valueOf(result.conclusion()) : "当班主管";
            String message = "【升级】工单 " + pi.businessKey() + " 资产 "
                    + pi.variables().getOrDefault("asset_code", "未绑定") + " 科室 "
                    + pi.variables().getOrDefault("dept_code", "未知") + " 当前节点「" + a.nodeName()
                    + "」已等待 " + waited + " 分钟，请 " + target + " 介入。";
            boolean ok = notifier.send(pi.businessKey(), a.nodeKey(), message);
            db.jobs.finish(key(), pi.businessKey(), period, ok ? "DELIVERED" : "FAILED", target + " :: " + message);
            sent++;
        }
        return "升级 " + sent + " 条（阈值 " + threshold + " 分钟）";
    }
}
