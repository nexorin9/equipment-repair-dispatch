package org.chaosforge.repair.intake;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.Idempotency;
import org.chaosforge.repair.connector.OutboundConnector;
import org.chaosforge.repair.connector.WritebackQueue;
import org.chaosforge.repair.decision.DecisionTable;
import org.chaosforge.repair.domain.DecisionResult;
import org.chaosforge.repair.domain.FaultCard;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.flowcore.StateGuard;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.json.JsonParser;
import org.chaosforge.repair.store.Db;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 主干纵切的第二段：故障卡 → 决策选路 → 状态守卫 → 幂等回写（或明确标记回写未完成）。
 *
 * <p>本服务只复用现有模块，不新增对外 HTTP 面；台账未配置时不发请求、不假装成功，
 * 请求体与幂等键进入 pending_writeback 队列，供人工重投。
 */
public final class SliceService {

    private final AppConfig config;
    private final PrintStream out;

    public SliceService(AppConfig config, PrintStream out) {
        this.config = config;
        this.out = out;
    }

    /** intake 纵切收尾：把第一条故障卡另存为固定路径，便于人工直接打开核对。 */
    public Path writeFaultCardSnapshot() throws IOException {
        Path outDir = config.ensureOutDir();
        List<Path> cards = new ArrayList<>();
        try (var s = Files.list(outDir)) {
            s.filter(p -> p.getFileName().toString().startsWith("fault-card-REQ-")
                    && p.getFileName().toString().endsWith(".json")
                    && !p.getFileName().toString().equals("fault-card.json"))
                    .sorted().forEach(cards::add);
        }
        if (cards.isEmpty()) {
            throw new IllegalArgumentException("没有找到 intake 产物 fault-card-REQ-*.json；请先跑 intake。");
        }
        Path target = outDir.resolve("fault-card.json");
        Files.writeString(target, Files.readString(cards.get(0), StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        out.println("产物：" + target);
        return target;
    }

    /** dispatch 纵切：逐单决策 + 守卫 + 幂等回写（未配置台账时入待补写队列）。 */
    public List<Path> dispatch() throws IOException {
        Path outDir = config.ensureOutDir();
        Path migration = config.home().resolve("migrations/001_init.sql");
        List<Path> products = new ArrayList<>();
        try (Db db = Db.open(config.workDb(), migration)) {
            FlowRuntime runtime = new FlowRuntime(db);
            DecisionTable decisions = new DecisionTable(config.home().resolve("config/decisions.yaml"), db);
            FieldMapper mapper = new FieldMapper(config.home().resolve("config/field-mapping.yaml"));
            WritebackQueue queue = new WritebackQueue(db);
            boolean configured = config.has(AppConfig.EQUIPMENT_BASE_URL) && config.has(AppConfig.EQUIPMENT_TOKEN);
            for (RepairOrder order : db.orders.listAll()) {
                Map<String, Object> vars = variables(order);
                DecisionResult priority = decisions.evaluate("priority", vars, order.repairNo());
                String priorityValue = priority.matched() ? String.valueOf(priority.conclusion()) : "p4";
                if (!priority.matched()) {
                    db.events.append(order.repairNo(), "decision", "system", "NO_CONCLUSION",
                            "优先级决策无结论，保守取 p4：" + priority.reason());
                }
                runtime.startInstance(order.repairNo(), Map.of(
                        "asset_code", order.assetCode() == null ? "" : order.assetCode(),
                        "dept_code", order.deptCode() == null ? "" : order.deptCode(),
                        "raw_text", faultText(order),
                        "priority", priorityValue,
                        "reported_at", order.reportedAt() == null ? "" : order.reportedAt(),
                        "assignee", order.assignedEngineer() == null ? "" : order.assignedEngineer()));
                StateGuard.canTransition(State.DISPATCHED, State.ACCEPTED);
                String key = Idempotency.key(order.assetCode(), order.reportedAt());
                String state = "回写未完成";
                String receipt = null;
                if (configured) {
                    // 真实端点可用时由 LedgerWriteService 负责签字回写；这里只校验幂等键与守卫，不越过验收时点。
                    state = "草稿已落库，待验收签字回写";
                    db.events.append(order.repairNo(), "dispatch", "system", "DISPATCH_DECIDED",
                            "优先级 " + priorityValue + "；幂等键 " + key + "；验收签字前不回写 closed");
                } else {
                    OutboundConnector.Request request = new OutboundConnector.Request("writeRepairOrder",
                            mapper.path("writeRepairOrder"), "POST", Map.of(), mapper
                                    .request("writeRepairOrder", vars).toString(),
                            order.repairNo(), key);
                    queue.enqueue(order.repairNo(), request,
                            "资产台账未配置：需设置 EQUIPMENT_BASE_URL 与 EQUIPMENT_TOKEN 后人工重投", 3);
                    db.events.append(order.repairNo(), "dispatch", "system", "WRITEBACK_PENDING",
                            "台账未配置，请求进入 pending_writeback；幂等键 " + key);
                }
                RepairOrder saved = new RepairOrder(order.repairNo(), order.reportedAt(), order.assetCode(),
                        order.deptCode(), order.deptName(), priorityValue, State.DISPATCHED,
                        order.assignedEngineer(), order.disposalNote(), null,
                        configured ? "LOCAL" : "PENDING", receipt, null, order.                        faultCardJson(),
                        "1.0.0",
                        configured ? null : "回写未完成：台账未配置", order.createdAt());
                db.orders.save(saved);

                Json.Obj doc = Json.obj()
                        .put("repair_no", order.repairNo())
                        .put("asset_code", order.assetCode() == null ? "" : order.assetCode())
                        .put("dept_code", order.deptCode() == null ? "" : order.deptCode())
                        .put("priority", priorityValue)
                        .put("state", State.DISPATCHED.apiValue())
                        .put("receipt_no", receipt)
                        .put("idempotency_key", key)
                        .put("writeback", state)
                        .put("decision", Json.obj()
                                .put("key", "priority")
                                .put("status", priority.status().name())
                                .put("rule_id", priority.ruleId() == null ? "" : priority.ruleId())
                                .put("chain", priority.chain().stream().map(t -> Json.obj()
                                        .put("rule_id", t.ruleId())
                                        .put("matched", t.matched())
                                        .put("detail", t.detail())).toList()))
                        .put("generated_at", LocalDateTime.now().toString());
                Path file = outDir.resolve("repair-order-" + order.repairNo() + ".json");
                Files.writeString(file, doc.toPretty(), StandardCharsets.UTF_8);
                products.add(file);
                out.println("--- " + order.repairNo() + " ---");
                out.println("优先级：" + priorityValue + "（" + priority.status() + " / "
                        + (priority.ruleId() == null ? "无命中规则" : priority.ruleId()) + "）");
                out.println("状态：" + State.DISPATCHED.apiValue() + "；回写：" + state + "；幂等键：" + key);
                out.println("产物：" + file);
            }
            if (products.isEmpty()) {
                throw new IllegalArgumentException("工单表为空：请先跑 intake --input <报修文件>。");
            }
            out.println("工作态库：" + config.workDb() + "；待补写 " + db.pending.countPending() + " 条");
        }
        return products;
    }

    private static Map<String, Object> variables(RepairOrder order) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("repair_no", order.repairNo());
        vars.put("asset_code", order.assetCode() == null ? "" : order.assetCode());
        vars.put("dept_code", order.deptCode() == null ? "" : order.deptCode());
        vars.put("priority", order.priority());
        vars.put("fault_card", order.faultCardJson() == null ? "{}" : order.faultCardJson());
        vars.put("assigned_engineer", order.assignedEngineer() == null ? "" : order.assignedEngineer());
        vars.put("state", State.DISPATCHED.apiValue());
        vars.put("disposal_note", order.disposalNote() == null ? "" : order.disposalNote());
        vars.put("closed_at", "");
        vars.put("reported_at", order.reportedAt() == null ? "" : order.reportedAt());
        vars.put("tier", "unknown");
        vars.put("stopped", false);
        vars.put("device_stopped", false);
        vars.put("symptom_code", "");
        try {
            Object parsed = JsonParser.object(order.faultCardJson() == null ? "{}" : order.faultCardJson());
            if (parsed instanceof Map<?, ?> card) {
                Object code = card.get("symptom_code");
                vars.put("symptom_code", code == null ? "" : String.valueOf(code));
                if (card.get("device_candidates") instanceof List<?> devices && !devices.isEmpty()
                        && devices.get(0) instanceof Map<?, ?> device && device.get("tier") != null) {
                    vars.put("tier", String.valueOf(device.get("tier")));
                }
            }
        } catch (RuntimeException ignored) {
            // 故障卡 JSON 不可解析时保持空值，决策表会给出 UNKNOWN，不静默当假。
        }
        return vars;
    }

    private static String faultText(RepairOrder order) {
        try {
            Object parsed = JsonParser.object(order.faultCardJson() == null ? "{}" : order.faultCardJson());
            if (parsed instanceof Map<?, ?> card && card.get("symptom_text") != null) {
                return String.valueOf(card.get("symptom_text"));
            }
        } catch (RuntimeException ignored) {
            // 退化为单号，保证实例变量不为空但不编造原话。
        }
        return order.repairNo();
    }
}
