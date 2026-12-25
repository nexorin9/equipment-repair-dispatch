package org.chaosforge.repair.jobs;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.domain.ActivityInstance;
import org.chaosforge.repair.domain.ProcessInstance;
import org.chaosforge.repair.store.Db;

import java.time.LocalDateTime;

/** 超时催办：扫描 waitingSince 超节点时限的活动实例，发企业微信 webhook。 */
public final class ReminderJob implements Job {

    private final Db db;
    private final AppConfig config;
    private final WebhookNotifier notifier;

    public ReminderJob(Db db, AppConfig config, WebhookNotifier notifier) {
        this.db = db;
        this.config = config;
        this.notifier = notifier;
    }

    @Override
    public String key() {
        return "timeout-reminder";
    }

    @Override
    public long intervalSeconds() {
        return config.yamlInt("jobs.pollIntervalSeconds", 30);
    }

    @Override
    public String run(String period) {
        int threshold = config.yamlInt("jobs.reminderAfterMinutes", 40);
        int sent = 0;
        for (ActivityInstance a : db.activities.listAll()) {
            if (!"WAITING".equalsIgnoreCase(a.nodeState())) {
                continue;
            }
            ProcessInstance pi = db.processes.findById(a.processInstanceId());
            if (pi == null || a.waitedMinutes(LocalDateTime.now()) < threshold) {
                continue;
            }
            if (!db.jobs.claim(key(), pi.businessKey(), period)) {
                continue;
            }
            String message = "【催办】工单 " + pi.businessKey() + " 在「" + a.nodeName()
                    + "」已等待 " + a.waitedMinutes(LocalDateTime.now()) + " 分钟，请当班工程师尽快处理。";
            boolean ok = notifier.send(pi.businessKey(), a.nodeKey(), message);
            db.jobs.finish(key(), pi.businessKey(), period, ok ? "DELIVERED" : "FAILED", message);
            sent++;
        }
        return "催办 " + sent + " 条（阈值 " + threshold + " 分钟）";
    }
}
