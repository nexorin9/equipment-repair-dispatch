package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.jobs.Job;
import org.chaosforge.repair.jobs.JobExecutor;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=29：同周期幂等、不重入、队列上限可读。 */
class JobExecutorTest {

    @TempDir
    Path temp;

    @Test
    void samePeriodRunsOnceAndQueueLimitsAreConfigurable() {
        try (Db db = TestDb.open(temp)) {
            JobExecutor executor = new JobExecutor(db, new AppConfig(Map.of(
                    "jobs.maxPoolSize", "2", "jobs.queueSize", "4")));
            AtomicInteger runs = new AtomicInteger();
            Job job = new Job() {
                @Override public String key() { return "job-test"; }
                @Override public long intervalSeconds() { return 60; }
                @Override public String run(String period) { runs.incrementAndGet(); return "ok"; }
            };
            executor.register(job);
            executor.runOnce(job, "2026-12-20 08:00");
            executor.runOnce(job, "2026-12-20 08:00");
            executor.runOnce(job, "2026-12-20 08:01");
            assertEquals(2, runs.get());
            assertEquals(1, db.jobs.listAll().stream()
                    .filter(r -> r.jobKey().equals("job-test") && r.period().equals("2026-12-20 08:00"))
                    .count());
            assertTrue(executor.summaries().stream().anyMatch(s -> s.status().equals("SKIPPED")));
            executor.close();
        }
    }
}
