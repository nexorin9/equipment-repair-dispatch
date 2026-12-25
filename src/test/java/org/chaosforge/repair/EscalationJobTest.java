package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.decision.DecisionTable;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.jobs.EscalationJob;
import org.chaosforge.repair.jobs.ReminderJob;
import org.chaosforge.repair.jobs.WebhookNotifier;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=30：超时催办与升级走同一 webhook，同周期不重复。 */
class EscalationJobTest {

    @TempDir
    Path temp;

    @Test
    void reminderAndEscalationSendOncePerPeriod() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            status[0] = 200;
            return "{\"errcode\":0}";
        }); Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of(AppConfig.WECOM_WEBHOOK_URL, server.url() + "/hook"));
            WebhookNotifier notifier = new WebhookNotifier(config, new HttpTransport(), RetryPolicy.defaults(), db);
            FlowRuntime runtime = new FlowRuntime(db);
            runtime.startInstance("REQ-ESC001", Map.of("asset_code", "AST-1", "priority", "p1",
                    "assignee", "工程师乙"));
            for (var a : db.activities.listAll()) {
                db.activities.save(new org.chaosforge.repair.domain.ActivityInstance(a.activityInstanceId(),
                        a.processInstanceId(), a.parentActivityInstanceId(), a.nodeKey(), a.nodeName(),
                        "WAITING", "工程师乙", LocalDateTime.now().minusMinutes(130).toString(), null, a.createdAt()));
            }
            var reminder = new ReminderJob(db, config, notifier);
            var escalation = new EscalationJob(db, config, new DecisionTable(Path.of("config/decisions.yaml"), db),
                    notifier);
            reminder.run("2026-12-21 08:00");
            escalation.run("2026-12-21 08:00");
            reminder.run("2026-12-21 08:00");
            escalation.run("2026-12-21 08:00");
            assertEquals(2, server.recorded().size());
        }
    }
}
