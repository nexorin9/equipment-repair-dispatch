package org.chaosforge.repair.jobs;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.ledger.LedgerReconcileService;

import java.time.LocalDate;

/** 对账作业：拉取台账状态与本地逐单比对，差异进入待核对清单。 */
public final class ReconcileJob implements Job {

    private final AppConfig config;
    private final LedgerReconcileService service;

    public ReconcileJob(AppConfig config, LedgerReconcileService service) {
        this.config = config;
        this.service = service;
    }

    @Override
    public String key() {
        return "ledger-reconcile";
    }

    @Override
    public long intervalSeconds() {
        return config.yamlInt("jobs.pollIntervalSeconds", 30);
    }

    @Override
    public String run(String period) {
        LocalDate today = LocalDate.now();
        var diffs = service.reconcile(today.minusDays(1).toString(), today.plusDays(1).toString());
        return "对账差异 " + diffs.size() + " 条";
    }
}
