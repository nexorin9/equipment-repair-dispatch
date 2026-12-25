package org.chaosforge.repair.jobs;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.store.Db;

/** 配件催货：awaiting_parts 工单按周期提醒配件到货，保留预计到货说明。 */
public final class PartsReminderJob implements Job {

    private final Db db;
    private final AppConfig config;
    private final WebhookNotifier notifier;

    public PartsReminderJob(Db db, AppConfig config, WebhookNotifier notifier) {
        this.db = db;
        this.config = config;
        this.notifier = notifier;
    }

    @Override
    public String key() {
        return "parts-reminder";
    }

    @Override
    public long intervalSeconds() {
        return config.yamlInt("jobs.pollIntervalSeconds", 30);
    }

    @Override
    public String run(String period) {
        int sent = 0;
        for (RepairOrder order : db.orders.listByState(State.AWAITING_PARTS)) {
            if (!db.jobs.claim(key(), order.repairNo(), period)) {
                continue;
            }
            String expected = order.pendingReason() == null ? "待供应商确认" : order.pendingReason();
            String message = "【配件催货】工单 " + order.repairNo() + " 资产 " + order.assetCode()
                    + " 处于待配件，预计到货：" + expected + "，请确认到货时间。";
            boolean ok = notifier.send(order.repairNo(), "awaiting_parts", message);
            db.jobs.finish(key(), order.repairNo(), period, ok ? "DELIVERED" : "FAILED", message);
            sent++;
        }
        return "配件催货 " + sent + " 条";
    }
}
