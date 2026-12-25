package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.decision.DecisionTable;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.jobs.DailyLedgerJob;
import org.chaosforge.repair.jobs.EscalationJob;
import org.chaosforge.repair.jobs.Job;
import org.chaosforge.repair.jobs.JobExecutor;
import org.chaosforge.repair.jobs.ReminderJob;
import org.chaosforge.repair.jobs.WebhookNotifier;
import org.chaosforge.repair.ledger.EquipmentLedgerClient;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class JobsTest {

    @TempDir
    Path temp;

    @Test
    void jobExecutorIsIdempotentWithinPeriodAndSkipsReentry() {
        try (Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of());
            JobExecutor executor = new JobExecutor(db, config);
            AtomicInteger runs = new AtomicInteger();
            Job job = new Job() {
                @Override public String key() { return "test-job"; }
                @Override public long intervalSeconds() { return 60; }
                @Override public String run(String period) { runs.incrementAndGet(); return "ok"; }
            };
            executor.register(job);
            executor.runOnce(job, "2026-12-14 10:00");
            executor.runOnce(job, "2026-12-14 10:00");
            executor.runOnce(job, "2026-12-14 10:01");
            assertEquals(2, runs.get());
            assertTrue(executor.summaries().stream().anyMatch(s -> s.status().equals("SKIPPED")));
            executor.close();
        }
    }

    @Test
    void reminderAndEscalationUseWebhookWithSamePeriodIdempotency() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            status[0] = 200;
            return "{\"errcode\":0}";
        }); Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of(AppConfig.WECOM_WEBHOOK_URL, server.url() + "/hook"));
            WebhookNotifier notifier = new WebhookNotifier(config, new HttpTransport(), RetryPolicy.defaults(), db);
            FlowRuntime runtime = new FlowRuntime(db);
            runtime.startInstance("REQ-JOB001", Map.of("asset_code", "AST-1", "priority", "p1",
                    "assignee", "工程师乙"));
            db.activities.listAll().forEach(a -> db.activities.save(new org.chaosforge.repair.domain.ActivityInstance(
                    a.activityInstanceId(), a.processInstanceId(), a.parentActivityInstanceId(), a.nodeKey(),
                    a.nodeName(), "WAITING", "工程师乙",
                    LocalDateTime.now().minusMinutes(130).toString(), null, a.createdAt())));

            ReminderJob reminder = new ReminderJob(db, config, notifier);
            EscalationJob escalation = new EscalationJob(db, config,
                    new DecisionTable(Path.of("config/decisions.yaml"), db), notifier);
            assertTrue(reminder.run("2026-12-14 10:00").contains("1"));
            assertTrue(escalation.run("2026-12-14 10:00").contains("1"));
            assertEquals(2, server.recorded().size());
            assertTrue(server.recorded().stream().anyMatch(r -> r.body().contains("催办")));
            assertTrue(server.recorded().stream().anyMatch(r -> r.body().contains("升级")));
            assertEquals(2, db.jobs.count("timeout-reminder", "REQ-JOB001", "2026-12-14 10:00")
                    + db.jobs.count("escalation", "REQ-JOB001", "2026-12-14 10:00"));
        }
    }

    @Test
    void webhookFailureCreatesIncidentAndVisibleNodeEvent() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            status[0] = 500;
            return "{\"error\":\"down\"}";
        }); Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of(AppConfig.WECOM_WEBHOOK_URL, server.url() + "/hook"));
            WebhookNotifier notifier = new WebhookNotifier(config, new HttpTransport(),
                    new RetryPolicy(1, 1, false), db);
            assertFalse(notifier.send("REQ-NOTIFY", "dispatched", "催办"));
            assertTrue(db.incidents.listByRepair("REQ-NOTIFY").stream()
                    .anyMatch(i -> i.type().equals(Incident.OUTBOUND_FAILED)));
            assertTrue(db.events.list("REQ-NOTIFY").stream()
                    .anyMatch(e -> e.detail().contains("催办未送达")));
        }
    }

    @Test
    void dailyLedgerUsesCaliberAndCountsOrders() throws Exception {
        try (Db db = TestDb.open(temp)) {
            String yesterday = LocalDateTime.now().minusDays(1).toLocalDate().toString();
            String reported = yesterday + "T08:00:00";
            String closed = yesterday + "T10:30:00";
            db.orders.save(new RepairOrder("REQ-LEDGER01", reported, "AST-1", "ICU", "重症医学科",
                    "p2", State.CLOSED, "工程师乙", "更换电源模块", closed, "SYNCED", "R-1", "closed",
                    "{}", "1.0.0", null, reported));
            db.orders.save(new RepairOrder("REQ-LEDGER02", reported, "AST-2", "ICU", "重症医学科",
                    "p3", State.IN_PROGRESS, "工程师乙", "", null, "LOCAL", null, null,
                    "{}", "1.0.0", null, reported));
            AppConfig config = new AppConfig(Map.of("erd.home", temp.toString()));
            System.setProperty("erd.home", temp.toString());
            DailyLedgerJob job = new DailyLedgerJob(db, config);
            String summary = job.run("2026-12-14 08:00");
            assertTrue(summary.contains("REQ-LEDGER") || summary.contains("2 单"));
            Path file = temp.resolve("out/ledger/" + yesterday + "-停机时长台账.csv");
            assertTrue(Files.exists(file), "产物路径：" + file);
            String csv = Files.readString(file);
            assertTrue(csv.contains(DailyLedgerJob.CALIBER));
            assertTrue(csv.contains("REQ-LEDGER01"));
            assertTrue(csv.contains("150"), "停机 150 分钟");
            System.clearProperty("erd.home");
        }
    }
}
