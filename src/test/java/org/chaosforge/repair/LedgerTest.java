package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.connector.WritebackQueue;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.ledger.AssetResolver;
import org.chaosforge.repair.ledger.EquipmentLedgerClient;
import org.chaosforge.repair.ledger.LedgerReconcileService;
import org.chaosforge.repair.ledger.LedgerWriteService;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LedgerTest {

    @TempDir
    Path temp;

    private static final String ASSETS = """
            [{"asset_code":"AST-1","asset_name":"监护仪A","model_code":"MX-1","dept_code":"ICU",
              "dept_name":"重症医学科","install_site":"ICU-3床","warranty_expire_date":"2027-01-01",
              "service_contract_no":"SC-1","status":"in_service"},
             {"asset_code":"AST-2","asset_name":"监护仪B","model_code":"MX-2","dept_code":"ICU",
              "dept_name":"重症医学科","install_site":"ICU-4床","warranty_expire_date":"2024-01-01",
              "status":"in_service"},
             {"asset_code":"AST-3","asset_name":"监护仪C","dept_code":"ICU","status":"in_service"}]
            """;

    private AppConfig config(String url) {
        return new AppConfig(Map.of(AppConfig.EQUIPMENT_BASE_URL, url,
                AppConfig.EQUIPMENT_TOKEN, "test-token"));
    }

    private EquipmentLedgerClient client(AppConfig config, Db db) {
        return new EquipmentLedgerClient(config, new HttpTransport(), new RetryPolicy(1, 1, false),
                new FieldMapper(Path.of("config/field-mapping.yaml")), db);
    }

    @Test
    void readUniqueAmbiguousZeroUnusableAndFailure() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            if (r.path().contains("fail")) {
                status[0] = 500;
                return "{\"error\":\"down\"}";
            }
            return ASSETS;
        }); Db db = TestDb.open(temp)) {
            EquipmentLedgerClient client = client(config(server.url()), db);
            AssetResolver resolver = new AssetResolver();
            assertEquals(AssetResolver.Status.UNIQUE, resolver.resolve("AST-1", client.listAssets("AST-1")).status());
            assertEquals(AssetResolver.Status.AMBIGUOUS, resolver.resolve("监护仪", client.listAssets("监护仪")).status());
            assertEquals(3, resolver.resolve("监护仪", client.listAssets("监护仪")).candidates().size());
            assertEquals(AssetResolver.Status.NONE, resolver.resolve("呼吸机", client.listAssets("呼吸机")).status());
            assertEquals(AssetResolver.Status.UNUSABLE, resolver.resolve("AST-3", client.listAssets("AST-3")).status());
            assertThrows(EquipmentLedgerClient.LedgerException.class,
                    () -> client.listAssets("fail"));
            assertEquals("Bearer test-token", server.recorded().get(0).authorization());
        }
    }

    @Test
    void missingModelAndContractStillBindsUniquely() {
        var assets = List.of(new org.chaosforge.repair.domain.Asset("AST-X", "监护仪", " ", "ICU", "重症医学科",
                "3床", "", "", "in_service"));
        var resolution = new AssetResolver().resolve("AST-X", assets);
        assertEquals(AssetResolver.Status.UNIQUE, resolution.status());
    }

    @Test
    void signoffOnlyWritesClosedOnceWithStableIdempotencyKey() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            status[0] = 200;
            return "{\"receipt_no\":\"R-1\",\"accepted_state\":\"closed\"}";
        }); Db db = TestDb.open(temp)) {
            EquipmentLedgerClient client = client(config(server.url()), db);
            FlowRuntime runtime = new FlowRuntime(db);
            runtime.startInstance("REQ-SIGN001", Map.of("asset_code", "AST-1", "assignee", "医工甲"));
            runtime.transition("REQ-SIGN001", State.ACCEPTED, "医工甲", "接单");
            runtime.transition("REQ-SIGN001", State.IN_PROGRESS, "工程师乙", "到场");
            runtime.transition("REQ-SIGN001", State.PENDING_VERIFICATION, "工程师乙", "处置完成");
            String now = LocalDateTime.now().toString();
            RepairOrder order = new RepairOrder("REQ-SIGN001", now, "AST-1", "ICU", "重症医学科",
                    "p2", State.PENDING_VERIFICATION, "工程师乙", "更换显示屏", null, "LOCAL", null, null,
                    "{}", "1.0.0", null, now);
            LedgerWriteService service = new LedgerWriteService(db, client, runtime, new WritebackQueue(db));
            service.saveDraft(order);
            assertEquals(0, server.recorded().size(), "验收前不得发 POST");

            var result = service.signoff("REQ-SIGN001", "科室丙", "已修复，验收通过");
            assertEquals("R-1", result.receiptNo());
            assertEquals(1, server.recorded().size());
            String key = server.recorded().get(0).idempotencyKey();
            assertEquals(org.chaosforge.repair.connector.Idempotency.key("AST-1", now), key);
            assertTrue(server.recorded().get(0).body().contains("\"state\": \"closed\""));
            assertTrue(server.recorded().get(0).body().contains("\"closed_at\""));
            assertEquals(State.CLOSED, db.orders.find("REQ-SIGN001").state());
            assertEquals("SYNCED", db.orders.find("REQ-SIGN001").syncState());

            assertThrows(RuntimeException.class, () -> service.signoff("REQ-SIGN001", "科室丙", "重复签字"));
            assertEquals(1, server.recorded().size(), "重复签字不产生第二次回写");
        }
    }

    @Test
    void reconcileIdentifiesThreeDiffsKeepsManualNoteAndReplayIsIdempotent() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            status[0] = 200;
            return "[{\"repair_no\":\"REQ-R1\",\"state\":\"closed\"},"
                    + "{\"repair_no\":\"REQ-REMOTE\",\"state\":\"dispatched\"}]";
        }); Db db = TestDb.open(temp)) {
            String now = LocalDateTime.now().toString();
            db.orders.save(new RepairOrder("REQ-R1", now, "AST-1", "ICU", "重症医学科", "p2",
                    State.IN_PROGRESS, "工程师乙", "人工备注：勿覆盖", null, "LOCAL", null, null,
                    "{}", "1.0.0", null, now));
            db.orders.save(new RepairOrder("REQ-LOCAL", now, "AST-2", "ICU", "重症医学科", "p3",
                    State.DISPATCHED, "工程师乙", "", null, "LOCAL", null, null,
                    "{}", "1.0.0", null, now));
            LedgerReconcileService service = new LedgerReconcileService(db, client(config(server.url()), db));
            var diffs = service.reconcile("2026-12-01", "2026-12-31");
            assertEquals(3, diffs.size());
            assertEquals(State.CLOSED, db.orders.find("REQ-R1").state());
            assertTrue(db.orders.find("REQ-R1").disposalNote().contains("人工备注"));
            assertTrue(diffs.stream().anyMatch(d -> d.type() == LedgerReconcileService.Diff.LOCAL_ONLY));
            assertTrue(diffs.stream().anyMatch(d -> d.type() == LedgerReconcileService.Diff.LEDGER_ONLY));
            assertTrue(diffs.stream().anyMatch(d -> d.type() == LedgerReconcileService.Diff.STATE_MISMATCH));
        }
    }
}
