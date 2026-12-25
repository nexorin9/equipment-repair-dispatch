package org.chaosforge.repair.ui;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.connector.WritebackQueue;
import org.chaosforge.repair.domain.FaultCard;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.ActivityTree;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.flowcore.IncidentService;
import org.chaosforge.repair.intake.IntakeService;
import org.chaosforge.repair.ledger.EquipmentLedgerClient;
import org.chaosforge.repair.ledger.LedgerWriteService;
import org.chaosforge.repair.store.Db;
import org.chaosforge.repair.store.PendingWritebackRepository;
import org.chaosforge.repair.store.RepairOrderRepository;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 桌面窗口与工作态库之间的唯一桥：界面只调用这里，不直接写状态或拼业务规则。
 */
public final class DesktopModel {

    public record Snapshot(int active, int overdue, int pendingVerification, int pendingWriteback) {
    }

    public record CountCard(String title, int value, String hint) {
    }

    private final Db db;
    private final AppConfig config;
    private final FlowRuntime runtime;
    private final IncidentService incidents;

    public DesktopModel(Db db, AppConfig config) {
        this.db = db;
        this.config = config;
        this.runtime = new FlowRuntime(db);
        this.incidents = new IncidentService(db);
    }

    public Db db() {
        return db;
    }

    public AppConfig config() {
        return config;
    }

    public boolean ledgerConfigured() {
        return config.has(AppConfig.EQUIPMENT_BASE_URL) && config.has(AppConfig.EQUIPMENT_TOKEN);
    }

    public Snapshot snapshot() {
        List<RepairOrder> orders = db.orders.listAll();
        int active = (int) orders.stream().filter(o -> o.state() != State.CLOSED).count();
        int pendingVerification = (int) orders.stream()
                .filter(o -> o.state() == State.PENDING_VERIFICATION).count();
        int overdue = (int) db.activities.listAll().stream()
                .filter(a -> a.closedAt() == null && a.waitingSince() != null)
                .filter(a -> minutes(a.waitingSince()) > 60)
                .count();
        return new Snapshot(active, overdue, pendingVerification, db.pending.countPending());
    }

    public List<CountCard> cards() {
        Snapshot s = snapshot();
        return List.of(
                new CountCard("在途单数", s.active(), "未关闭工单"),
                new CountCard("逾期数", s.overdue(), "等待超过 60 分钟"),
                new CountCard("待验收数", s.pendingVerification(), "等科室签字"),
                new CountCard("回写未完成", s.pendingWriteback(), "待补写队列"));
    }

    public List<RepairOrder> orders() {
        return db.orders.listAll();
    }

    public List<ActivityTree.Node> tree(String repairNo) {
        return new ActivityTree(db).buildTree(repairNo);
    }

    public List<PendingWritebackRepository.Item> pending() {
        return db.pending.listAll();
    }

    /** 确认后才启动实例；repair_no 由「资产指代 + 原话」幂等派生。 */
    public RepairOrder createOrder(String rawText, String assetHint, FaultCard card, String assetCode,
                                   String deptCode, String assignee, String priority) {
        String repairNo = IntakeService.generateRepairNo(assetHint, rawText);
        String now = LocalDateTime.now().toString();
        RepairOrder order = new RepairOrder(repairNo, now, assetCode == null ? "" : assetCode,
                deptCode == null ? "" : deptCode, deptCode == null ? "" : deptCode, priority,
                State.DISPATCHED, assignee == null ? "" : assignee, "", null,
                ledgerConfigured() ? "LOCAL" : "PENDING", null, null,
                card == null ? "{}" : card.toJson().toString(), "1.0.0",
                ledgerConfigured() ? null : "回写未完成：台账未配置", now);
        db.orders.save(order);
        runtime.startInstance(repairNo, Map.of(
                "asset_code", order.assetCode(),
                "dept_code", order.deptCode(),
                "raw_text", rawText,
                "fault_card", order.faultCardJson(),
                "priority", priority,
                "reported_at", now,
                "assignee", order.assignedEngineer()));
        db.events.append(repairNo, "dispatch", "医工甲", "DISPATCHED",
                "优先级 " + priority + "；" + (ledgerConfigured() ? "台账已配置" : "台账未配置，回写未完成"));
        if (!ledgerConfigured()) {
            db.events.append(repairNo, "writeback", "system", "WRITEBACK_PENDING",
                    "资产台账未配置：验收签字前可继续本地处置，重投需补齐环境变量");
        }
        return order;
    }

    public void transition(String repairNo, State to, String actor, String detail) {
        runtime.transition(repairNo, to, actor, detail);
        RepairOrder order = db.orders.find(repairNo);
        if (order != null) {
            db.orders.save(order.withState(to));
        }
    }

    /** 派单只改接单人，不改变业务状态；状态在数据派单时已为 DISPATCHED。 */
    public void assign(String repairNo, String engineer) {
        RepairOrder order = db.orders.find(repairNo);
        if (order == null) {
            throw new IllegalArgumentException("工单不存在：" + repairNo);
        }
        db.orders.save(new RepairOrder(repairNo, order.reportedAt(), order.assetCode(), order.deptCode(),
                order.deptName(), order.priority(), order.state(), engineer, order.disposalNote(),
                order.closedAt(), order.syncState(), order.receiptNo(), order.acceptedState(),
                order.faultCardJson(), order.specVersion(), order.pendingReason(), order.createdAt()));
        runtime.setVariable(repairNo, "assignee", engineer, null);
        db.events.append(repairNo, "dispatched", "医工甲", "ASSIGNED", "派单给 " + engineer);
    }

    /** 验收签字是唯一的 closed 回写触发点；台账不可达时保留 PENDING 并显式提示。 */
    public String signoff(String repairNo, String actor, String note) {
        EquipmentLedgerClient client = new EquipmentLedgerClient(config, new HttpTransport(),
                RetryPolicy.defaults(), new FieldMapper(config.home().resolve("config/field-mapping.yaml")), db);
        LedgerWriteService service = new LedgerWriteService(db, client, runtime, new WritebackQueue(db));
        try {
            var result = service.signoff(repairNo, actor, note);
            return "已回写，回执 " + result.receiptNo();
        } catch (EquipmentLedgerClient.LedgerException e) {
            return "回写未完成（" + e.result() + "）：" + e.getMessage() + "；可在待补写队列人工重投";
        }
    }

    public String disposeIncident(String id, IncidentService.Disposition disposition,
                                  String actor, String opinion, Runnable retry) {
        try {
            incidents.dispose(id, disposition, actor, opinion, retry);
            return "已处置：" + disposition;
        } catch (RuntimeException e) {
            return "处置失败：" + e.getMessage();
        }
    }

    public void appendEvent(String repairNo, String node, String actor, String action, String detail) {
        db.events.append(repairNo, node, actor, action, detail);
    }

    private static long minutes(String iso) {
        try {
            return java.time.Duration.between(LocalDateTime.parse(iso), LocalDateTime.now()).toMinutes();
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
