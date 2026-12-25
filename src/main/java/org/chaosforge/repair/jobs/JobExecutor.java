package org.chaosforge.repair.jobs;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.store.Db;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 有界线程池 + 到点触发 + 不重入 + 同周期幂等；队列满跳过并记运行摘要。 */
public final class JobExecutor implements AutoCloseable {

    public record RunSummary(String job, String period, String status, String detail) {
    }

    private final Db db;
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final List<RunSummary> summaries = new ArrayList<>();
    private final ThreadPoolExecutor workers;
    private final ScheduledExecutorService scheduler;

    public JobExecutor(Db db, AppConfig config) {
        this.db = db;
        int pool = Math.max(1, config.yamlInt("jobs.maxPoolSize", 4));
        int queue = Math.max(1, config.yamlInt("jobs.queueSize", 64));
        this.workers = new ThreadPoolExecutor(pool, pool, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(queue), new ThreadPoolExecutor.DiscardPolicy());
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "erd-job-scheduler");
            t.setDaemon(true);
            return t;
        });
    }

    public JobExecutor register(Job job) {
        jobs.put(job.key(), job);
        return this;
    }

    public void start() {
        jobs.values().forEach(job -> scheduler.scheduleAtFixedRate(
                () -> tick(job), 1, Math.max(1, job.intervalSeconds()), TimeUnit.SECONDS));
    }

    /** 到点触发入口；上一轮未完成或队列满时跳过，不阻塞 UI 线程。 */
    public void tick(Job job) {
        if (!running.add(job.key())) {
            record(job, period(), "SKIPPED", "上一轮未完成，跳过（不重入）");
            return;
        }
        try {
            workers.execute(() -> {
                try {
                    runOnce(job, period());
                } finally {
                    running.remove(job.key());
                }
            });
        } catch (RuntimeException e) {
            running.remove(job.key());
            record(job, period(), "SKIPPED", "队列满，作业跳过：" + e.getMessage());
        }
    }

    /** 幂等执行：同一 job_key + repair_no + period 只生效一次。 */
    public RunSummary runOnce(Job job, String period) {
        if (!db.jobs.claim(job.key(), "", period)) {
            RunSummary s = new RunSummary(job.key(), period, "SKIPPED", "本周期已执行过");
            record(s);
            return s;
        }
        try {
            String detail = job.run(period);
            db.jobs.finish(job.key(), "", period, "SUCCESS", detail);
            RunSummary s = new RunSummary(job.key(), period, "SUCCESS", detail);
            record(s);
            return s;
        } catch (RuntimeException e) {
            db.jobs.finish(job.key(), "", period, "FAILED", e.getMessage());
            RunSummary s = new RunSummary(job.key(), period, "FAILED", String.valueOf(e.getMessage()));
            record(s);
            return s;
        }
    }

    public List<RunSummary> summaries() {
        return List.copyOf(summaries);
    }

    public int pendingCount() {
        return db.pending.countPending();
    }

    private void record(Job job, String period, String status, String detail) {
        record(new RunSummary(job.key(), period, status, detail));
    }

    private void record(RunSummary summary) {
        synchronized (summaries) {
            summaries.add(summary);
        }
    }

    public static String period() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        workers.shutdownNow();
    }
}
