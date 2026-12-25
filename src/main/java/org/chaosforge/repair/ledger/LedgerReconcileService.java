package org.chaosforge.repair.ledger;

import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.store.Db;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 回执对账：差异分类 + 以台账为准 + 保留人工备注 + 待补写人工重投。 */
public final class LedgerReconcileService {

    public enum Diff { LOCAL_ONLY, LEDGER_ONLY, STATE_MISMATCH }

    public record Difference(Diff type, String repairNo, String localState, String ledgerState, String detail) {
    }

    private final Db db;
    private final EquipmentLedgerClient client;

    public LedgerReconcileService(Db db, EquipmentLedgerClient client) {
        this.db = db;
        this.client = client;
    }

    public List<Difference> reconcile(String from, String to) {
        Map<String, String> ledgerStates = client.readRepairOrders(from, to);
        Map<String, RepairOrder> local = new LinkedHashMap<>();
        db.orders.listAll().forEach(o -> local.put(o.repairNo(), o));
        List<Difference> diffs = new ArrayList<>();
        for (Map.Entry<String, RepairOrder> e : local.entrySet()) {
            String remote = ledgerStates.remove(e.getKey());
            if (remote == null) {
                diffs.add(new Difference(Diff.LOCAL_ONLY, e.getKey(), e.getValue().state().apiValue(), null,
                        "台账缺该工单，本地留待核对"));
            } else if (!remote.equalsIgnoreCase(e.getValue().state().apiValue())) {
                diffs.add(new Difference(Diff.STATE_MISMATCH, e.getKey(),
                        e.getValue().state().apiValue(), remote, "状态不同，以台账为准并保留人工备注"));
                applyAuthoritative(e.getValue(), remote);
            }
        }
        ledgerStates.forEach((no, state) -> diffs.add(new Difference(Diff.LEDGER_ONLY, no, null, state,
                "本地缺该工单，仅列入待核对清单")));
        return diffs;
    }

    private void applyAuthoritative(RepairOrder order, String remoteState) {
        State authoritative;
        try {
            authoritative = State.fromApi(remoteState);
        } catch (IllegalArgumentException e) {
            authoritative = order.state();
        }
        RepairOrder updated = new RepairOrder(order.repairNo(), order.reportedAt(), order.assetCode(),
                order.deptCode(), order.deptName(), order.priority(), authoritative, order.assignedEngineer(),
                order.disposalNote(), order.closedAt(), "SYNCED", order.receiptNo(), remoteState,
                order.faultCardJson(), order.specVersion(), "对账修正：" + remoteState, order.createdAt());
        db.orders.save(updated);
        db.incidents.save(Incident.create("INC-" + UUID.randomUUID().toString().substring(0, 12),
                order.repairNo(), "reconcile", Incident.RECONCILE_CONFLICT,
                "本地 " + order.state().apiValue() + "，台账 " + remoteState + "；已以台账为准，人工备注保留"));
        db.events.append(order.repairNo(), "reconcile", "system", "LEDGER_AUTHORITATIVE",
                remoteState + "；人工备注保留");
    }

    public List<org.chaosforge.repair.store.PendingWritebackRepository.Item> pendingItems() {
        return db.pending.listAll();
    }

    public boolean replay(String queueId, org.chaosforge.repair.connector.OutboundConnector connector) {
        var item = db.pending.listAll().stream().filter(i -> i.queueId().equals(queueId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("待补写项不存在：" + queueId));
        return new org.chaosforge.repair.connector.WritebackQueue(db).replay(item, connector);
    }

    public static String yesterdayRange() {
        LocalDate yesterday = LocalDate.now().minusDays(1);
        return yesterday + "|" + yesterday;
    }
}
