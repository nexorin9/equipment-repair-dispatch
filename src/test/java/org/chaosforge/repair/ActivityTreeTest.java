package org.chaosforge.repair;

import org.chaosforge.repair.domain.ActivityInstance;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.flowcore.ActivityTree;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ActivityTreeTest {

    @TempDir
    Path temp;

    @Test
    void threeLevelTreeKeepsParentChildAndIncidentCounts() {
        try (Db db = TestDb.open(temp)) {
            FlowRuntime runtime = new FlowRuntime(db);
            var pi = runtime.startInstance("REQ-TREE001", Map.of("asset_code", "AST-9"));
            String pid = pi.processInstanceId();
            closeExisting(db, pid);
            String now = LocalDateTime.now().minusMinutes(75).toString();
            save(db, "A1", pid, null, "wait_dispatch", "WAITING", now);
            save(db, "A2", pid, "A1", "dispatched", "WAITING", now);
            save(db, "A3", pid, "A2", "accepted", "WAITING", now);
            db.incidents.save(Incident.create("INC-TREE01", "REQ-TREE001", "accepted",
                    Incident.OUTBOUND_FAILED, "台账超时"));
            db.incidents.save(Incident.create("INC-TREE02", "REQ-TREE001", "accepted",
                    Incident.MAPPING_FAILED, "缺 closed_at 映射"));

            var tree = new ActivityTree(db).buildTree(pid);
            assertEquals(1, tree.size());
            var root = tree.get(0);
            assertEquals(1, root.childCount());
            assertEquals(75L, root.waitedMinutes());
            var child = root.children().get(0);
            assertEquals("A2", child.activity().activityInstanceId());
            assertEquals(1, child.childCount());
            var leaf = child.children().get(0);
            assertEquals(2, leaf.incidentCount());
            assertEquals("台账超时", leaf.incidents().get(0).reason());
        }
    }

    @Test
    void orphanAndUnknownStateAreVisibleInsteadOfHidden() {
        try (Db db = TestDb.open(temp)) {
            FlowRuntime runtime = new FlowRuntime(db);
            var pi = runtime.startInstance("REQ-TREE002", Map.of("asset_code", "AST-9"));
            closeExisting(db, pi.processInstanceId());
            save(db, "O1", pi.processInstanceId(), "MISSING-PARENT", "in_progress", "BOGUS",
                    LocalDateTime.now().minusMinutes(10).toString());
            var tree = new ActivityTree(db).buildTree(pi.processInstanceId());
            assertEquals(1, tree.size());
            assertTrue(tree.get(0).orphan());
            assertTrue(tree.get(0).unknownState());
            assertEquals("状态未知", tree.get(0).nodeName());
        }
    }

    private static void closeExisting(Db db, String pid) {
        String now = LocalDateTime.now().toString();
        for (var a : db.activities.listByProcess(pid)) {
            if (a.closedAt() == null) {
                db.activities.save(new ActivityInstance(a.activityInstanceId(), a.processInstanceId(),
                        a.parentActivityInstanceId(), a.nodeKey(), a.nodeName(), "COMPLETED",
                        a.waitingUser(), a.waitingSince(), now, a.createdAt()));
            }
        }
    }

    private static void save(Db db, String id, String pid, String parent, String node, String state, String since) {
        db.activities.save(new ActivityInstance(id, pid, parent, node, node, state, "医工甲", since, null,
                LocalDateTime.now().toString()));
    }
}
