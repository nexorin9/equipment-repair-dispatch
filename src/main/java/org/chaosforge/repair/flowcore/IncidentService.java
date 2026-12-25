package org.chaosforge.repair.flowcore;

import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.store.Db;

import java.util.UUID;

/** incident 创建 / 解决 / 注解与人工三处置；所有处置必须留下意见。 */
public final class IncidentService {

    public enum Disposition { RETRY, OFFLINE_HANDLED, REJECT }

    private final Db db;

    public IncidentService(Db db) {
        this.db = db;
    }

    public Incident create(String repairNo, String nodeKey, String type, String reason) {
        Incident incident = Incident.create("INC-" + UUID.randomUUID().toString().substring(0, 12),
                repairNo, nodeKey, type, reason);
        db.incidents.save(incident);
        db.events.append(repairNo, nodeKey, "system", "INCIDENT_CREATED", type + " :: " + reason);
        return incident;
    }

    /** resolve 幂等：重复解决返回既有结果，不重复清理关联记录。 */
    public Incident resolve(String incidentId, String actor, String opinion) {
        Incident i = require(incidentId);
        if (i.state().equals(Incident.RESOLVED)) {
            return i;
        }
        requireOpinion(opinion);
        Incident resolved = i.resolved(actor).annotated(opinion, actor);
        db.incidents.save(resolved);
        db.events.append(i.repairNo(), i.nodeKey(), actor, "INCIDENT_RESOLVED", opinion);
        return resolved;
    }

    public Incident annotate(String incidentId, String actor, String opinion) {
        Incident i = require(incidentId);
        requireOpinion(opinion);
        Incident annotated = i.annotated(opinion, actor);
        db.incidents.save(annotated);
        db.events.append(i.repairNo(), i.nodeKey(), actor, "INCIDENT_ANNOTATED", opinion);
        return annotated;
    }

    /**
     * 人工三处置：
     * RETRY 重新投递（回调成功即解决）；OFFLINE_HANDLED 关闭但保留单据；REJECT 退回并记录原因。
     */
    public Incident dispose(String incidentId, Disposition disposition, String actor, String opinion,
                            Runnable retryAction) {
        Incident i = require(incidentId);
        if (i.state().equals(Incident.RESOLVED)) {
            throw new IllegalStateException("incident 已解决，不能再次处置：" + incidentId);
        }
        requireOpinion(opinion);
        if (disposition == Disposition.RETRY && retryAction != null) {
            retryAction.run();
        }
        String action = switch (disposition) {
            case RETRY -> "INCIDENT_RETRY";
            case OFFLINE_HANDLED -> "INCIDENT_OFFLINE_HANDLED";
            case REJECT -> "INCIDENT_REJECTED";
        };
        db.events.append(i.repairNo(), i.nodeKey(), actor, action, opinion);
        return resolve(incidentId, actor, disposition + " :: " + opinion);
    }

    private Incident require(String id) {
        Incident i = db.incidents.find(id);
        if (i == null) {
            throw new IllegalArgumentException("incident 不存在：" + id);
        }
        return i;
    }

    private static void requireOpinion(String opinion) {
        if (opinion == null || opinion.isBlank()) {
            throw new IllegalArgumentException("处置必须写明意见（操作人 · 时间 · 意见），不得为空");
        }
    }
}
