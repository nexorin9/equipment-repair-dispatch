package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.model.ModelGateway;
import org.chaosforge.repair.model.OpenAiCompatibleGateway;
import org.chaosforge.repair.model.Provider;
import org.chaosforge.repair.model.ProviderRegistry;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** task.json id=21：Provider 按配置切换后业务侧行为一致，未注册 Provider 显式失败。 */
class ProviderSwitchTest {

    private static final String CONTENT =
            "{\"symptom_code\":\"SCR-BLACKSCREEN\",\"confidence\":0.9}";

    private static final class StubProvider implements Provider {
        private final String name;
        private int calls;

        StubProvider(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public ChatResponse chat(ChatRequest request) {
            calls++;
            assertEquals("hospital-assistant", request.model());
            assertTrue(request.responseFormat().containsKey("json_schema"));
            return new ChatResponse(CONTENT, 12, 8);
        }

        int calls() {
            return calls;
        }
    }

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
        return new ModelGateway.Request(ModelGateway.CallType.EXTRACT, "REQ-PROVIDER",
                "3床监护仪黑屏", Map.of("asset_code", "AST-1"), schema());
    }

    private static OpenAiCompatibleGateway gateway(ProviderRegistry registry, String provider) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put(AppConfig.MODEL_BASE_URL, "http://unused.invalid");
        env.put(AppConfig.MODEL_API_KEY, "test-key");
        env.put(AppConfig.MODEL_NAME, "hospital-assistant");
        env.put("MODEL_PROVIDER", provider);
        return new OpenAiCompatibleGateway(new AppConfig(env), registry, null);
    }

    @Test
    void switchingProviderKeepsOutcomeIdentical() {
        StubProvider a = new StubProvider("provider-a");
        StubProvider b = new StubProvider("provider-b");
        ProviderRegistry registry = new ProviderRegistry().register(a).register(b);
        assertTrue(registry.has("provider-a"));
        assertEquals(2, registry.all().size());

        ModelGateway.Outcome first = gateway(registry, "provider-a").call(request());
        ModelGateway.Outcome second = gateway(registry, "provider-b").call(request());

        assertEquals(ModelGateway.Status.OK, first.status());
        assertEquals(ModelGateway.Status.OK, second.status());
        assertEquals(first.data(), second.data());
        assertEquals("SCR-BLACKSCREEN", second.data().get("symptom_code"));
        assertEquals(1, first.attempts());
        assertEquals(1, second.attempts());
        assertEquals(1, a.calls());
        assertEquals(1, b.calls());
    }

    @Test
    void unregisteredProviderFailsExplicitly() {
        ProviderRegistry registry = new ProviderRegistry().register(new StubProvider("provider-a"));
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> gateway(registry, "missing-provider").call(request()));
        assertTrue(ex.getMessage().contains("未注册的 Provider"));
    }
}
