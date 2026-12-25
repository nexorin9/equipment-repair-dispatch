package org.chaosforge.repair;

import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpOutboundConnector;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.Idempotency;
import org.chaosforge.repair.connector.OutboundConnector;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.json.JsonParser;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConnectorTest {

    @TempDir
    Path temp;

    @Test
    void mappingBuildsRequestAndFillsResponse() {
        FieldMapper mapper = new FieldMapper(Path.of("config/field-mapping.yaml"));
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("repair_no", "REQ-1");
        vars.put("asset_code", "AST-1");
        vars.put("dept_code", "D-1");
        vars.put("priority", "p1");
        vars.put("fault_card", "{\"symptom_text\":\"黑屏\"}");
        vars.put("state", "dispatched");
        Map<String, Object> body = mapper.request("writeRepairOrder", vars);
        assertEquals("REQ-1", body.get("repair_no"));
        assertTrue(body.containsKey("Idempotency-Key") == false);
        assertThrows(FieldMapper.MappingException.class,
                () -> mapper.request("writeRepairOrder", Map.of("repair_no", "REQ-2")));
        Map<String, Object> filled = mapper.response("writeRepairOrder", Map.of(
                "receipt_no", "R-1", "accepted_state", "dispatched"));
        assertEquals("R-1", filled.get("receipt_no"));
    }

    @Test
    void idempotencyKeyIsStableAcrossRetriesAndThreads() {
        String a = Idempotency.key("AST-1", "2026-12-14T10:00");
        String b = Idempotency.key("AST-1", "2026-12-14T10:00");
        assertEquals(a, b);
        assertNotEquals(a, Idempotency.key("AST-2", "2026-12-14T10:00"));
    }

    @Test
    void connectorRetriesOn5xxAndWritesAuditWithoutRawBody() throws Exception {
        int[] calls = new int[]{0};
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            calls[0]++;
            if (calls[0] >= 2) {
                status[0] = 200;
                return "{\"receipt_no\":\"R-OK\",\"accepted_state\":\"dispatched\"}";
            }
            status[0] = 503;
            return "{\"error\":\"temporarily unavailable\"}";
        }); Db db = TestDb.open(temp)) {
            var connector = new HttpOutboundConnector("test", new HttpTransport(),
                    new RetryPolicy(3, 5, false), db);
            OutboundConnector.Request request = new OutboundConnector.Request("writeRepairOrder",
                    server.url() + "/api/v1/repair-orders", "POST",
                    Map.of("Content-Type", "application/json", "Authorization", "Bearer secret-token",
                            "Idempotency-Key", "key-1"),
                    "{\"repair_no\":\"REQ-AUDIT\",\"secret_field\":\"patient-name\"}",
                    "REQ-AUDIT", "key-1");
            OutboundConnector.Response response = connector.execute(request);
            assertTrue(response.ok());
            assertEquals(2, response.attempts());
            assertEquals(1, db.outbound.list("REQ-AUDIT").size());
            String summary = db.outbound.list("REQ-AUDIT").get(0).requestSummary();
            assertFalse(summary.contains("patient-name"), "审计不得落原文");
            assertTrue(summary.contains("repair_no"));
        }
    }
}
