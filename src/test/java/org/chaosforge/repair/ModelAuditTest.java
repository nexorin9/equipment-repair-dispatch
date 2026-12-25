package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.model.ModelGateway;
import org.chaosforge.repair.model.OpenAiCompatibleGateway;
import org.chaosforge.repair.model.Provider;
import org.chaosforge.repair.model.ProviderRegistry;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=20：字段齐全、默认不落原文、按 repair_no 查全序列。 */
class ModelAuditTest {

    @TempDir
    Path temp;

    @Test
    void auditHasHashesAndCanBeQueriedByRepairNo() {
        try (Db db = TestDb.open(temp)) {
            Provider provider = new Provider() {
                @Override public String name() { return "stub"; }
                @Override public ChatResponse chat(ChatRequest r) {
                    return new ChatResponse("{\"symptom_code\":\"SCR-BLACKSCREEN\",\"confidence\":0.9}", 12, 3);
                }
            };
            AppConfig config = new AppConfig(Map.of(AppConfig.MODEL_BASE_URL, "http://127.0.0.1:1/v1",
                    AppConfig.MODEL_API_KEY, "k", "MODEL_PROVIDER", "stub"));
            OpenAiCompatibleGateway gateway = new OpenAiCompatibleGateway(config,
                    new ProviderRegistry().register(provider), db);
            ModelGateway.Request request = new ModelGateway.Request(ModelGateway.CallType.EXTRACT,
                    "REQ-MODELAUDIT", "患者张三的监护仪黑屏", Map.of(),
                    Map.of("required", List.of("symptom_code", "confidence")));
            assertEquals(ModelGateway.Status.OK, gateway.call(request).status());
            var calls = db.modelCalls.list("REQ-MODELAUDIT");
            assertEquals(1, calls.size());
            var call = calls.get(0);
            assertNull(call.debugExcerpt());
            assertNotNull(call.inputHash());
            assertNotNull(call.outputHash());
            assertTrue(call.validationResult().startsWith("OK"));
            assertEquals("fault-card-v3", call.promptVersion());
            assertTrue(call.latencyMs() >= 0);
        }
    }
}
