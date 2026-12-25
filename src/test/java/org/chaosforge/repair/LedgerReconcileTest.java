package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.ledger.EquipmentLedgerClient;
import org.chaosforge.repair.ledger.LedgerReconcileService;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=34：三类差异识别，以台账为准且保留人工备注。 */
class LedgerReconcileTest {

    @TempDir
    Path temp;

    @Test
    void threeDiffTypesAndManualNoteSurvives() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            status[0] = 200;
            return "[{\"repair_no\":\"REQ-REC1\",\"state\":\"closed\"},"
                    + "{\"repair_no\":\"REQ-REMOTE2\",\"state\":\"dispatched\"}]";
        }); Db db = TestDb.open(temp)) {
            String now = LocalDateTime.now().toString();
            db.orders.save(new RepairOrder("REQ-REC1", now, "AST-1", "ICU", "重症医学科", "p2",
                    State.IN_PROGRESS, "工程师乙", "人工备注：勿覆盖", null, "LOCAL", null, null,
                    "{}", "1.0.0", null, now));
            db.orders.save(new RepairOrder("REQ-LOCAL2", now, "AST-2", "ICU", "重症医学科", "p3",
                    State.DISPATCHED, "工程师乙", "", null, "LOCAL", null, null,
                    "{}", "1.0.0", null, now));
            var config = new AppConfig(Map.of(AppConfig.EQUIPMENT_BASE_URL, server.url(),
                    AppConfig.EQUIPMENT_TOKEN, "t"));
            var client = new EquipmentLedgerClient(config, new HttpTransport(), new RetryPolicy(1, 1, false),
                    new FieldMapper(Path.of("config/field-mapping.yaml")), db);
            var diffs = new LedgerReconcileService(db, client).reconcile("2026-12-01", "2026-12-31");
            assertEquals(3, diffs.size());
            assertEquals(State.CLOSED, db.orders.find("REQ-REC1").state());
            assertTrue(db.orders.find("REQ-REC1").disposalNote().contains("人工备注"));
        }
    }
}
