package org.chaosforge.repair.flowcore;

import org.chaosforge.repair.domain.ActivityInstance;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.domain.ProcessInstance;
import org.chaosforge.repair.store.Db;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 在途工单树的唯一数据源：一次 SQL 取全部活动实例后在内存组父子，避免 N+1。
 * 状态缺失或非法的节点显式标「状态未知」并保留在树中。
 */
public final class ActivityTree {

    public record Node(ActivityInstance activity, String nodeName, long waitedMinutes, int childCount,
                       int incidentCount, boolean orphan, boolean unknownState, List<Incident> incidents,
                       List<Node> children) {
    }

    private static final Set<String> VALID_STATES = Set.of("WAITING", "ACTIVE", "COMPLETED", "DONE", "UNKNOWN");

    private final Db db;

    public ActivityTree(Db db) {
        this.db = db;
    }

    public List<Node> buildTree(String processInstanceId) {
        ProcessInstance process = db.processes.findByBusinessKey(processInstanceId);
        if (process == null) {
            process = db.processes.findById(processInstanceId);
        }
        String pid = process == null ? processInstanceId : process.processInstanceId();
        String repairNo = process == null ? processInstanceId : process.businessKey();
        List<ActivityInstance> all = db.activities.listByProcess(pid);
        Map<String, List<Incident>> incidentsByNode = new LinkedHashMap<>();
        for (Incident i : db.incidents.listByRepair(repairNo)) {
            incidentsByNode.computeIfAbsent(i.nodeKey(), k -> new ArrayList<>()).add(i);
        }
        Map<String, List<ActivityInstance>> childrenByParent = new LinkedHashMap<>();
        Set<String> ids = new java.util.HashSet<>();
        List<ActivityInstance> active = all.stream().filter(a -> a.closedAt() == null).toList();
        for (ActivityInstance a : active) {
            ids.add(a.activityInstanceId());
            childrenByParent.computeIfAbsent(a.parentActivityInstanceId() == null ? "" : a.parentActivityInstanceId(),
                    k -> new ArrayList<>()).add(a);
        }
        LocalDateTime now = LocalDateTime.now();
        List<Node> roots = new ArrayList<>();
        for (ActivityInstance a : active) {
            boolean orphan = a.parentActivityInstanceId() != null && !ids.contains(a.parentActivityInstanceId());
            if (a.parentActivityInstanceId() == null || orphan) {
                roots.add(build(a, all, childrenByParent, incidentsByNode, now, orphan));
            }
        }
        return roots;
    }

    private Node build(ActivityInstance a, List<ActivityInstance> all,
                       Map<String, List<ActivityInstance>> childrenByParent,
                       Map<String, List<Incident>> incidentsByNode, LocalDateTime now, boolean orphan) {
        List<ActivityInstance> children = childrenByParent.getOrDefault(a.activityInstanceId(), List.of());
        List<Node> childNodes = new ArrayList<>();
        for (ActivityInstance c : children) {
            childNodes.add(build(c, all, childrenByParent, incidentsByNode, now, false));
        }
        List<Incident> incidents = incidentsByNode.getOrDefault(a.nodeKey(), List.of());
        boolean unknown = a.nodeState() == null || !VALID_STATES.contains(a.nodeState());
        String name = unknown ? "状态未知" : (a.nodeName() == null ? a.nodeKey() : a.nodeName());
        return new Node(a, name, a.waitedMinutes(now), children.size(), incidents.size(), orphan, unknown,
                incidents, childNodes);
    }
}
