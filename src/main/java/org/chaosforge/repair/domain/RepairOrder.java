package org.chaosforge.repair.domain;

import java.time.LocalDateTime;

/** 工单实体：repair_no 是单据唯一键，asset_code 是资产权威绑定。 */
public record RepairOrder(
        String repairNo,
        String reportedAt,
        String assetCode,
        String deptCode,
        String deptName,
        String priority,
        State state,
        String assignedEngineer,
        String disposalNote,
        String closedAt,
        String syncState,
        String receiptNo,
        String acceptedState,
        String faultCardJson,
        String specVersion,
        String pendingReason,
        String createdAt) {

    public RepairOrder {
        if (state == null) {
            state = State.DISPATCHED;
        }
        if (createdAt == null) {
            createdAt = LocalDateTime.now().toString();
        }
    }

    public RepairOrder withState(State next) {
        return new RepairOrder(repairNo, reportedAt, assetCode, deptCode, deptName, priority, next,
                assignedEngineer, disposalNote, closedAt, syncState, receiptNo, acceptedState,
                faultCardJson, specVersion, pendingReason, createdAt);
    }

    public RepairOrder withSync(String sync, String receipt, String accepted) {
        return new RepairOrder(repairNo, reportedAt, assetCode, deptCode, deptName, priority, state,
                assignedEngineer, disposalNote, closedAt, sync, receipt, accepted,
                faultCardJson, specVersion, pendingReason, createdAt);
    }
}
