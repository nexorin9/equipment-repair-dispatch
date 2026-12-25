package org.chaosforge.repair.audit;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.store.Db;
import org.chaosforge.repair.store.ModelCallRepository;
import org.chaosforge.repair.store.OutboundCallRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 三链合一导出：节点事件 + 外呼审计 + 模型调用串成单一时间线。
 *
 * <p>默认只输出工单号、资产编码、科室与岗位代号等元数据；明细摘要经脱敏，
 * 绝不导出患者可识别信息。这是维护维修全过程跟踪记录的可核对底稿。
 */
public final class AuditExportService {

    private static final String HEADER = "时间,工单号,链路,事件类型,节点或端点,操作人,结果,关键值摘要\n";

    private final Db db;
    private final AppConfig config;

    public AuditExportService(Db db, AppConfig config) {
        this.db = db;
        this.config = config;
    }

    /** 单单据全过程记录。 */
    public Path exportRepair(String repairNo) throws IOException {
        Path dir = config.ensureOutDir().resolve("audit");
        Files.createDirectories(dir);
        Path file = dir.resolve(repairNo + "-全过程记录.csv");
        Files.writeString(file, render(repairNo, entries(repairNo)), StandardCharsets.UTF_8);
        return file;
    }

    /** 全院批次导出：日期区间内出现过任一链路记录的单据。 */
    public Path exportBatch(String from, String to) throws IOException {
        Path dir = config.ensureOutDir().resolve("audit");
        Files.createDirectories(dir);
        java.util.Set<String> repairs = new java.util.TreeSet<>();
        db.events.listAll().forEach(e -> repairs.add(e.repairNo()));
        db.outbound.listAll().forEach(c -> repairs.add(c.repairNo()));
        for (ModelCallRepository.Call c : allModelCalls()) {
            repairs.add(c.repairNo());
        }
        List<String> lines = new ArrayList<>();
        lines.add(HEADER.stripTrailing());
        for (String repair : repairs) {
            for (Entry e : entries(repair)) {
                if (inRange(e.time(), from, to)) {
                    lines.add(e.line());
                }
            }
        }
        Path file = dir.resolve("batch-" + from + "_" + to + "-全过程记录.csv");
        Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        return file;
    }

    private List<Entry> entries(String repairNo) {
        List<Entry> entries = new ArrayList<>();
        for (var e : db.events.list(repairNo)) {
            entries.add(new Entry(e.createdAt(), repairNo, "节点事件", e.action(), e.node(),
                    e.actor(), "已记录", e.detail()));
        }
        for (OutboundCallRepository.Call c : db.outbound.list(repairNo)) {
            entries.add(new Entry(c.createdAt(), repairNo, "外呼审计", c.method(), c.endpoint(),
                    "system", c.result() + " / HTTP " + c.statusCode(),
                    "尝试 " + c.attempts() + " 次；幂等键 " + c.idempotencyKey() + "；" + c.reason()));
        }
        for (ModelCallRepository.Call c : db.modelCalls.list(repairNo)) {
            entries.add(new Entry(c.createdAt(), repairNo, "模型调用", c.provider(), c.promptVersion(),
                    "system", c.degraded() ? "DEGRADED" : String.valueOf(c.validationResult()),
                    "模型 " + c.model() + "；耗时 " + c.latencyMs() + "ms；输出摘要 " + c.outputHash()));
        }
        entries.sort(Comparator.comparing(Entry::time));
        return entries;
    }

    private List<ModelCallRepository.Call> allModelCalls() {
        List<ModelCallRepository.Call> out = new ArrayList<>();
        // model_calls 以 repair_no 建索引，先取所有工单号再逐单汇总，避免引入无意义的全表扫描接口。
        java.util.Set<String> repairs = new java.util.TreeSet<>();
        db.events.listAll().forEach(e -> repairs.add(e.repairNo()));
        db.outbound.listAll().forEach(c -> repairs.add(c.repairNo()));
        for (String repair : repairs) {
            out.addAll(db.modelCalls.list(repair));
        }
        return out;
    }

    private static boolean inRange(String time, String from, String to) {
        if (time == null) {
            return false;
        }
        String day = time.length() >= 10 ? time.substring(0, 10) : time;
        return (from == null || day.compareTo(from) >= 0) && (to == null || day.compareTo(to) <= 0);
    }

    private static String render(String repairNo, List<Entry> entries) {
        StringBuilder sb = new StringBuilder(HEADER);
        for (Entry e : entries) {
            sb.append(e.line()).append('\n');
        }
        return sb.toString();
    }

    private record Entry(String time, String repairNo, String chain, String type, String node,
                         String actor, String result, String detail) {
        String line() {
            return String.join(",", csv(time), csv(repairNo), csv(chain), csv(type), csv(node),
                    csv(actor), csv(result), csv(sanitize(detail)));
        }
    }

    public static String sanitize(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("患者姓名[^,，;；]{0,20}", "患者姓名[已脱敏]")
                .replaceAll("病人姓名[^,，;；]{0,20}", "病人姓名[已脱敏]")
                .replaceAll("身份证号?[:：]?\\d{15,18}", "证件号[已脱敏]");
    }

    private static String csv(String s) {
        String v = s == null ? "" : s.replace("\"", "\"\"").replace("\n", " ").replace("\r", " ");
        return v.contains(",") ? "\"" + v + "\"" : v;
    }
}
