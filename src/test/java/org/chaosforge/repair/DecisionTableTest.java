package org.chaosforge.repair;

import org.chaosforge.repair.decision.DecisionTable;
import org.chaosforge.repair.domain.DecisionResult;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DecisionTableTest {

    @TempDir
    Path temp;

    private DecisionTable table(Db db) {
        return new DecisionTable(Path.of("config/decisions.yaml"), db);
    }

    @Test
    void sameInputHasStableResultAcross100Runs() {
        try (Db db = TestDb.open(temp)) {
            DecisionTable table = table(db);
            Map<String, Object> vars = base();
            vars.put("tier", "monitoring");
            vars.put("symptom_code", "SCR-BLACKSCREEN");
            Object first = null;
            for (int i = 0; i < 100; i++) {
                DecisionResult r = table.evaluate("priority", vars);
                if (first == null) {
                    first = r.conclusion();
                }
                assertEquals(first, r.conclusion());
                assertEquals("P-MONITOR-BLACK", r.ruleId());
            }
            assertEquals("p2", first);
        }
    }

    @Test
    void warrantyExpiryBoundaryAndRuleOrder() {
        try (Db db = TestDb.open(temp)) {
            DecisionTable table = table(db);
            Map<String, Object> vars = base();
            vars.put("warranty_expired", false);
            assertEquals(false, table.evaluate("outsource", vars).conclusion());
            assertEquals("O-IN-WARRANTY", table.evaluate("outsource", vars).ruleId());

            vars.put("warranty_expired", true);
            vars.put("service_contract_no", null);
            vars.put("vendor_only", true);
            DecisionResult outsource = table.evaluate("outsource", vars);
            assertEquals(true, outsource.conclusion());
            assertEquals("O-VENDOR-ONLY", outsource.ruleId(), "规则顺序：特殊条件先于一般条件");
        }
    }

    @Test
    void emptyTableReturnsNoConclusionInsteadOfImplicitFallback() {
        DecisionTable empty = new DecisionTable(Map.of("priority", new DecisionTable.Table(
                "priority", "空表", java.util.List.of())), null);
        DecisionResult r = empty.evaluate("priority", Map.of());
        assertEquals(DecisionResult.Status.NO_CONCLUSION, r.status());
        assertNull(r.conclusion());
        assertTrue(r.reason().contains("隐含结果"));
    }

    @Test
    void chainReasonsAndSnapshotReplay() {
        try (Db db = TestDb.open(temp)) {
            DecisionTable table = table(db);
            Map<String, Object> vars = base();
            vars.put("tier", "general");
            DecisionResult r = table.evaluate("priority", vars, "REQ-EXPLAIN");
            assertTrue(r.chain().size() >= 3, "考察过的规则逐条留痕");
            assertTrue(r.chain().stream().anyMatch(t -> !t.matched() && t.detail().contains("条件不满足")));
            assertEquals(1, db.decisions.list("REQ-EXPLAIN").size());
            String snapshotId = db.decisions.list("REQ-EXPLAIN").get(0).id();
            assertTrue(table.replay(snapshotId, vars));
        }
    }

    @Test
    void missingVariableIsClassifiedAsUnknown() {
        try (Db db = TestDb.open(temp)) {
            DecisionResult r = table(db).evaluate("priority", Map.of());
            assertEquals(DecisionResult.Status.UNKNOWN, r.status());
            assertTrue(r.reason().contains("变量缺失"));
        }
    }

    private static Map<String, Object> base() {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("tier", "general");
        vars.put("symptom_code", "SCR-NOWORK");
        vars.put("device_stopped", false);
        vars.put("priority", "p4");
        vars.put("warranty_expired", false);
        vars.put("warranty_expire_date", "2027-01-01");
        vars.put("service_contract_no", "SC-1");
        vars.put("model_eol", false);
        vars.put("vendor_only", false);
        vars.put("parts_available", true);
        vars.put("wait_minutes", 10);
        return vars;
    }
}
