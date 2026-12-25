package org.chaosforge.repair.domain;

import java.time.LocalDateTime;
import java.util.List;

/** 节点级失败事件；人工处置必须带注解。 */
public record Incident(
        String incidentId,
        String repairNo,
        String nodeKey,
        String type,
        String state,
        String reason,
        List<String> annotations,
        String operator,
        String createdAt,
        String resolvedAt) {

    public static final String OPEN = "OPEN";
    public static final String RESOLVED = "RESOLVED";

    public static final String OUTBOUND_FAILED = "OUTBOUND_FAILED";
    public static final String MAPPING_FAILED = "MAPPING_FAILED";
    public static final String ILLEGAL_TRANSITION = "ILLEGAL_TRANSITION";
    public static final String MODEL_DEGRADED = "MODEL_DEGRADED";
    public static final String RECONCILE_CONFLICT = "RECONCILE_CONFLICT";

    public static Incident create(String id, String repairNo, String nodeKey, String type, String reason) {
        return new Incident(id, repairNo, nodeKey, type, OPEN, reason, List.of(), null,
                LocalDateTime.now().toString(), null);
    }

    public Incident annotated(String text, String who) {
        List<String> next = new java.util.ArrayList<>(annotations);
        next.add(LocalDateTime.now() + " / " + who + " :: " + text);
        return new Incident(incidentId, repairNo, nodeKey, type, state, reason, next, who, createdAt, resolvedAt);
    }

    public Incident resolved(String who) {
        return new Incident(incidentId, repairNo, nodeKey, type, RESOLVED, reason, annotations, who,
                createdAt, LocalDateTime.now().toString());
    }
}
