package org.chaosforge.repair.ledger;

import org.chaosforge.repair.connector.WritebackQueue;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.flowcore.StateGuard;
import org.chaosforge.repair.store.Db;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/** 回写时点守卫：只有科室验收签字（待验收 → 已关闭）才发 closed 与 closed_at。 */
public final class LedgerWriteService {

    private final Db db;
    private final EquipmentLedgerClient client;
    private final FlowRuntime runtime;
    private final WritebackQueue queue;

    public LedgerWriteService(Db db, EquipmentLedgerClient client, FlowRuntime runtime, WritebackQueue queue) {
        this.db = db;
        this.client = client;
        this.runtime = runtime;
        this.queue = queue;
    }

    /** 派单等非验收节点只写本地草稿，不回写台账。 */
    public void saveDraft(RepairOrder order) {
        db.orders.save(order);
        db.events.append(order.repairNo(), "writeback", "system", "DRAFT_SAVED",
                "处置结论为本地草稿，验收签字前不回写台账");
    }

    /** 验收签字：先守卫，再回写，回执与本地状态比对，失败入待补写队列。 */
    public EquipmentLedgerClient.WriteResult signoff(String repairNo, String actor, String disposalNote) {
        RepairOrder current = db.orders.find(repairNo);
        if (current == null) {
            throw new IllegalArgumentException("工单不存在：" + repairNo);
        }
        try {
            StateGuard.transition(current.state(), State.CLOSED, repairNo);
            if (!StateGuard.isSignoffPath(current.state(), State.CLOSED)) {
                throw new StateGuard.IllegalTransitionException("只有待验收 → 已关闭允许回写 closed：" + repairNo);
            }
        } catch (StateGuard.IllegalTransitionException e) {
            db.incidents.save(Incident.create("INC-" + UUID.randomUUID().toString().substring(0, 12),
                    repairNo, "verification", Incident.ILLEGAL_TRANSITION, e.getMessage()));
            db.events.append(repairNo, "verification", actor, "ILLEGAL_SIGNOFF", e.getMessage());
            throw e;
        }
        String closedAt = LocalDateTime.now().toString();
        RepairOrder signed = new RepairOrder(repairNo, current.reportedAt(), current.assetCode(),
                current.deptCode(), current.deptName(), current.priority(), State.PENDING_VERIFICATION,
                current.assignedEngineer(), disposalNote, null, current.syncState(), current.receiptNo(),
                current.acceptedState(), current.faultCardJson(), current.specVersion(), current.pendingReason(),
                current.createdAt());
        db.orders.save(signed);
        Map<String, Object> vars = client.buildWriteVariables(signed, signed.faultCardJson());
        vars.put("state", State.CLOSED.apiValue());
        vars.put("closed_at", closedAt);
        try {
            EquipmentLedgerClient.WriteResult result = client.writeRepairOrder(repairNo, signed.assetCode(),
                    signed.reportedAt(), vars);
            if (!State.CLOSED.apiValue().equalsIgnoreCase(result.acceptedState())) {
                db.incidents.save(Incident.create("INC-" + UUID.randomUUID().toString().substring(0, 12),
                        repairNo, "verification", Incident.RECONCILE_CONFLICT,
                        "回执状态 " + result.acceptedState() + " 与本地 closed 不一致"));
            }
            RepairOrder synced = signed.withState(State.CLOSED).withSync("SYNCED", result.receiptNo(),
                    result.acceptedState());
            RepairOrder closed = new RepairOrder(synced.repairNo(), synced.reportedAt(), synced.assetCode(),
                    synced.deptCode(), synced.deptName(), synced.priority(), State.CLOSED, synced.assignedEngineer(),
                    synced.disposalNote(), closedAt, synced.syncState(), synced.receiptNo(), synced.acceptedState(),
                    synced.faultCardJson(), synced.specVersion(), null, synced.createdAt());
            db.orders.save(closed);
            runtime.transition(repairNo, State.CLOSED, actor, "科室验收签字，回执 " + result.receiptNo());
            db.events.append(repairNo, "verification", actor, "SIGNOFF_SYNCED",
                    "回执 " + result.receiptNo() + "，状态 " + result.acceptedState());
            return result;
        } catch (EquipmentLedgerClient.LedgerException e) {
            RepairOrder unsynced = new RepairOrder(signed.repairNo(), signed.reportedAt(), signed.assetCode(),
                    signed.deptCode(), signed.deptName(), signed.priority(), State.PENDING_VERIFICATION,
                    signed.assignedEngineer(), disposalNote, null, "PENDING", null, null,
                    signed.faultCardJson(), signed.specVersion(), e.getMessage(), signed.createdAt());
            db.orders.save(unsynced);
            db.events.append(repairNo, "verification", actor, "SIGNOFF_WRITE_PENDING", e.getMessage());
            if (!"UNCONFIGURED".equals(e.result())) {
                var pending = client.buildWriteRequest(repairNo, signed.assetCode(), signed.reportedAt(), vars);
                queue.enqueue(repairNo, pending, e.getMessage(), 3);
            }
            throw e;
        }
    }
}
