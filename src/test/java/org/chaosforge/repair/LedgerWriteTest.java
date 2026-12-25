package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.connector.WritebackQueue;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.ledger.EquipmentLedgerClient;
import org.chaosforge.repair.ledger.LedgerWriteService;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=33：验收前不回写 closed，签字只回写一次且幂等键稳定。 */
class LedgerWriteTest {

    @TempDir
    Path temp;

    @Test
    void noClosedBeforeSignoffAndOneIdempotentWriteAfter() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            status[0] = 200;
            return "{\"receipt_no\":\"R-1\",\"accepted_state\":\"closed\"}";
        }); Db db = TestDb.open(temp)) {
            var config = new AppConfig(Map.of(AppConfig.EQUIPMENT_BASE_URL, server.url(),
                    AppConfig.EQUIPMENT_TOKEN, "t"));
            var client = new EquipmentLedgerClient(config, new HttpTransport(), new RetryPolicy(1, 1, false),
                    new FieldMapper(Path.of("config/field-mapping.yaml")), db);
            FlowRuntime runtime = new FlowRuntime(db);
            runtime.startInstance("REQ-WRITE001", Map.of("asset_code", "AST-1", "assignee", "医工甲"));
            runtime.transition("REQ-WRITE001", State.ACCEPTED, "医工甲", "接单");
            runtime.transition("REQ-WRITE001", State.IN_PROGRESS, "工程师乙", "到场");
            runtime.transition("REQ-WRITE001", State.PENDING_VERIFICATION, "工程师乙", "处置完成");
            String now = LocalDateTime.now().toString();
            db.orders.save(new RepairOrder("REQ-WRITE001", now, "AST-1", "ICU", "重症医学科", "p2",
                    State.PENDING_VERIFICATION, "工程师乙", "草稿", null, "LOCAL", null, null,
                    "{}", "1.0.0", null, now));
            var service = new LedgerWriteService(db, client, runtime, new WritebackQueue(db));
            service.saveDraft(db.orders.find("REQ-WRITE001"));
            assertEquals(0, server.recorded().size());

            var result = service.signoff("REQ-WRITE001", "科室丙", "验收通过");
            assertEquals("R-1", result.receiptNo());
            assertEquals(1, server.recorded().size());
            assertEquals(org.chaosforge.repair.connector.Idempotency.key("AST-1", now),
                    server.recorded().get(0).idempotencyKey());
            assertEquals(State.CLOSED, db.orders.find("REQ-WRITE001").state());
            assertThrows(RuntimeException.class, () -> service.signoff("REQ-WRITE001", "科室丙", "重复"));
            assertEquals(1, server.recorded().size());
        }
    }
}
