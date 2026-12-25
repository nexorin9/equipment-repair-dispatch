package org.chaosforge.repair;

import org.chaosforge.repair.decision.DecisionTable;
import org.chaosforge.repair.domain.DecisionResult;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=17：命中链、未命中原因分类、快照回放。 */
class DecisionExplainTest {

    @TempDir
    Path temp;

    private DecisionTable table(Db db) {
        return new DecisionTable(Path.of("config/decisions.yaml"), db);
    }

    @Test
    void chainAndReasonAreExplainable() {
        try (Db db = TestDb.open(temp)) {
            DecisionResult hit = table(db).evaluate("priority", Map.of("tier", "monitoring",
                    "symptom_code", "SCR-BLACKSCREEN"), "REQ-EXPLAIN1");
            assertEquals(DecisionResult.Status.MATCHED, hit.status());
            assertEquals("P-MONITOR-BLACK", hit.ruleId());
            assertTrue(hit.chain().stream().anyMatch(t -> t.ruleId().equals("P-LIFE-SUPPORT")));
            assertTrue(hit.chain().stream().anyMatch(t -> t.detail().contains("条件不满足")));

            DecisionResult unknown = table(db).evaluate("priority", Map.of(), "REQ-EXPLAIN2");
            assertEquals(DecisionResult.Status.UNKNOWN, unknown.status());
            assertTrue(unknown.reason().contains("变量缺失"));
            assertTrue(unknown.chain().stream().anyMatch(t -> t.detail().contains("变量缺失")));

            DecisionResult typeError = table(db).evaluate("escalate", Map.of("wait_minutes", "很长"), "REQ-EXPLAIN3");
            assertEquals(DecisionResult.Status.TYPE_ERROR, typeError.status());
            assertTrue(typeError.reason().contains("类型不匹配"));
        }
    }

    @Test
    void snapshotReplayReproducesConclusion() {
        try (Db db = TestDb.open(temp)) {
            DecisionTable decisions = table(db);
            Map<String, Object> vars = Map.of("tier", "monitoring", "symptom_code", "SCR-BLACKSCREEN");
            DecisionResult result = decisions.evaluate("priority", vars, "REQ-REPLAY");
            String id = db.decisions.list("REQ-REPLAY").get(0).id();
            assertTrue(decisions.replay(id, vars));
            assertEquals("p2", String.valueOf(result.conclusion()));
        }
    }
}
