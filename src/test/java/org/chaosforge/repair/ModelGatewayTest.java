package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.model.ModelGateway;
import org.chaosforge.repair.model.OpenAiCompatibleGateway;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModelGatewayTest {

    @TempDir
    Path temp;

    private static Map<String, Object> schema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("title", "fault_card");
        schema.put("type", "object");
        schema.put("properties", Map.of("symptom_code", Map.of("type", "string"),
                "confidence", Map.of("type", "number")));
        schema.put("required", List.of("symptom_code", "confidence"));
        return schema;
    }

    private static ModelGateway.Request request() {
        return new ModelGateway.Request(ModelGateway.CallType.EXTRACT, "REQ-MODEL001",
                "3床监护仪黑屏", Map.of("asset_code", "AST-1"), schema());
    }

    @Test
    void requestBodyHasSchemaAndPromptVersionAndResponseParses() throws Exception {
        List<String> bodies = new ArrayList<>();
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            bodies.add(r.body());
            status[0] = 200;
            return "{\"choices\":[{\"message\":{\"content\":\"{\\\"symptom_code\\\":\\\"SCR-BLACKSCREEN\\\",\\\"confidence\\\":0.9}\"}}],"
                    + "\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":8}}";
        }); Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of(AppConfig.MODEL_BASE_URL, server.url(),
                    AppConfig.MODEL_API_KEY, "test-key", AppConfig.MODEL_NAME, "hospital-assistant"));
            OpenAiCompatibleGateway gateway = new OpenAiCompatibleGateway(config, new HttpTransport(), db);
            assertTrue(gateway.configured());
            ModelGateway.Outcome outcome = gateway.call(request());
            assertEquals(ModelGateway.Status.OK, outcome.status());
            assertEquals("SCR-BLACKSCREEN", outcome.data().get("symptom_code"));
            assertEquals(1, outcome.attempts());
            assertTrue(bodies.get(0).contains("\"model\": \"hospital-assistant\""));
            assertTrue(bodies.get(0).contains("json_schema"));
            assertTrue(bodies.get(0).contains("3床监护仪黑屏"));
            assertEquals("Bearer test-key", server.recorded().get(0).authorization());
        }
    }

    @Test
    void schemaInvalidRetriesOnce() throws Exception {
        int[] calls = new int[]{0};
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            calls[0]++;
            status[0] = 200;
            return calls[0] == 1
                    ? "{\"choices\":[{\"message\":{\"content\":\"{\\\"symptom_code\\\":\\\"X\\\"}\"}}]}"
                    : "{\"choices\":[{\"message\":{\"content\":\"{\\\"symptom_code\\\":\\\"X\\\",\\\"confidence\\\":0.7}\"}}]}";
        }); Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of(AppConfig.MODEL_BASE_URL, server.url(),
                    AppConfig.MODEL_API_KEY, "k"));
            ModelGateway.Outcome outcome = new OpenAiCompatibleGateway(config, new HttpTransport(), db).call(request());
            assertEquals(ModelGateway.Status.OK, outcome.status());
            assertEquals(2, outcome.attempts());
        }
    }

    @Test
    void authErrorDoesNotRetryAndFiveXxRetries() throws Exception {
        int[] calls = new int[]{0};
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            calls[0]++;
            status[0] = 401;
            return "{\"error\":\"unauthorized\"}";
        }); Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of(AppConfig.MODEL_BASE_URL, server.url(),
                    AppConfig.MODEL_API_KEY, "bad"));
            ModelGateway.Outcome outcome = new OpenAiCompatibleGateway(config, new HttpTransport(), db).call(request());
            assertEquals(ModelGateway.Status.AUTH_ERROR, outcome.status());
            assertEquals(1, calls[0]);
            assertTrue(outcome.error().message().contains("未授权"));
        }
        calls[0] = 0;
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            calls[0]++;
            status[0] = 503;
            return "{\"error\":\"busy\"}";
        }); Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of(AppConfig.MODEL_BASE_URL, server.url(),
                    AppConfig.MODEL_API_KEY, "k"));
            ModelGateway.Outcome outcome = new OpenAiCompatibleGateway(config, new HttpTransport(), db).call(request());
            assertEquals(ModelGateway.Status.DEGRADED, outcome.status());
            assertEquals(3, calls[0], "超时/5xx 重试 2 次，共 3 次调用");
        }
    }

    @Test
    void unconfiguredGatewayDoesNotCallNetwork() {
        try (Db db = TestDb.open(temp)) {
            AppConfig config = new AppConfig(Map.of());
            OpenAiCompatibleGateway gateway = new OpenAiCompatibleGateway(config, new HttpTransport(), db);
            assertFalse(gateway.configured());
            assertEquals(ModelGateway.Status.UNCONFIGURED, gateway.call(request()).status());
        }
    }
}
