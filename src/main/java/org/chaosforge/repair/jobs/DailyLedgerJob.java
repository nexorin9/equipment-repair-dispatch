package org.chaosforge.repair.jobs;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.domain.ActivityInstance;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.store.Db;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 每日 08:00 停机时长与处置结论台账；停机口径写死在产物首行。 */
public final class DailyLedgerJob implements Job {

    public static final String CALIBER = "停机时长口径：待派单 → 验收签字，扣除外委等待；外委挂起期间不计停机。";

    private final Db db;
    private final AppConfig config;

    public DailyLedgerJob(Db db, AppConfig config) {
        this.db = db;
        this.config = config;
    }

    @Override
    public String key() {
        return "daily-ledger";
    }

    @Override
    public long intervalSeconds() {
        return 60L * 60 * 24;
    }

    @Override
    public String run(String period) {
        LocalDate yesterday = LocalDate.now().minusDays(1);
        Path outDir = config.ensureOutDir().resolve("ledger");
        try {
            Files.createDirectories(outDir);
            Path file = outDir.resolve(yesterday + "-停机时长台账.csv");
            List<RepairOrder> all = db.orders.listAll().stream()
                    .filter(o -> o.reportedAt() != null && o.reportedAt().startsWith(yesterday.toString()))
                    .collect(Collectors.toList());
            List<String> lines = new ArrayList<>();
            lines.add("# " + CALIBER);
            lines.add("工单号,资产编码,科室,优先级,状态,停机时长分钟,处置结论,外委单数,验收时间");
            List<Long> downtimes = new ArrayList<>();
            for (RepairOrder o : all) {
                long minutes = downtime(o);
                if (o.state() == State.CLOSED) {
                    downtimes.add(minutes);
                }
                lines.add(csv(o.repairNo()) + "," + csv(o.assetCode()) + "," + csv(o.deptCode()) + ","
                        + csv(o.priority()) + "," + o.state().apiValue() + "," + minutes + ","
                        + csv(o.disposalNote()) + "," + outsourceCount(o.repairNo()) + "," + csv(o.closedAt()));
            }
            long avg = downtimes.isEmpty() ? 0 : Math.round(downtimes.stream().mapToLong(Long::longValue).average().orElse(0));
            long max = downtimes.stream().mapToLong(Long::longValue).max().orElse(0);
            lines.add("# 汇总：工单 " + all.size() + " 单 / 已关闭 " + downtimes.size() + " 单 / 平均停机 "
                    + avg + " 分钟 / 最长停机 " + max + " 分钟 / 超时未闭环 "
                    + all.stream().filter(o -> o.state() != State.CLOSED).count() + " 单");
            Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
            return file + "（" + all.size() + " 单）";
        } catch (Exception e) {
            throw new IllegalStateException("生成每日台账失败：" + e.getMessage(), e);
        }
    }

    /** 待派单 → 验收签字，扣除外委等待；无法解析时间时返回 0 并显式留空口径。 */
    private long downtime(RepairOrder order) {
        if (order.createdAt() == null || order.closedAt() == null) {
            return 0;
        }
        try {
            long total = Duration.between(LocalDateTime.parse(order.createdAt()),
                    LocalDateTime.parse(order.closedAt())).toMinutes();
            long outsourced = 0;
            for (ActivityInstance a : db.activities.listAll()) {
                ProcessLookup lookup = processOf(a.processInstanceId());
                if (lookup != null && lookup.repairNo().equals(order.repairNo())
                        && "outsourced".equals(a.nodeKey()) && a.waitingSince() != null && a.closedAt() != null) {
                    outsourced += Duration.between(LocalDateTime.parse(a.waitingSince()),
                            LocalDateTime.parse(a.closedAt())).toMinutes();
                }
            }
            return Math.max(0, total - outsourced);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private ProcessLookup processOf(String processInstanceId) {
        var p = db.processes.findById(processInstanceId);
        return p == null ? null : new ProcessLookup(p.businessKey());
    }

    private record ProcessLookup(String repairNo) {
    }

    private long outsourceCount(String repairNo) {
        return db.events.list(repairNo).stream().filter(e -> "STATE_TRANSITION".equals(e.action())
                && e.detail() != null && e.detail().contains("outsourced")).count();
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        String v = value.replace("\"", "\"\"").replace("\n", " ").replace("\r", " ");
        return v.contains(",") ? "\"" + v + "\"" : v;
    }
}
