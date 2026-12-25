package org.chaosforge.repair;

import org.chaosforge.repair.connector.HttpOutboundConnector;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.OutboundConnector;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=28：状态码 / 尝试次数 / 请求摘要写审计，失败审计不影响主流程。 */
class OutboundAuditTest {

    @TempDir
    Path temp;

    @Test
    void callWritesStatusAttemptsAndSanitizedSummary() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            status[0] = 200;
            return "{\"ok\":true}";
        }); Db db = TestDb.open(temp)) {
            var connector = new HttpOutboundConnector("test", new HttpTransport(),
                    RetryPolicy.defaults(), db);
            OutboundConnector.Response response = connector.execute(new OutboundConnector.Request(
                    "test", server.url() + "/hook", "POST",
                    Map.of("Content-Type", "application/json", "Authorization", "Bearer secret"),
                    "{\"repair_no\":\"REQ-OUTAUDIT\",\"patient\":\"张三\"}", "REQ-OUTAUDIT", "key-1"));
            assertTrue(response.ok());
            var call = db.outbound.list("REQ-OUTAUDIT").get(0);
            assertEquals(200, call.statusCode());
            assertTrue(call.attempts() >= 1);
            assertTrue(call.requestSummary().contains("repair_no"));
            assertFalse(call.requestSummary().contains("张三"));
        }
    }
}
