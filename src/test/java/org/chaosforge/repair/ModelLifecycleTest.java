package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.domain.FaultCard;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.extract.ExtractGate;
import org.chaosforge.repair.extract.ExtractPipeline;
import org.chaosforge.repair.extract.Lexicon;
import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.model.ModelGateway;
import org.chaosforge.repair.model.OpenAiCompatibleGateway;
import org.chaosforge.repair.model.Provider;
import org.chaosforge.repair.model.ProviderRegistry;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ModelLifecycleTest {

    @TempDir
    Path temp;

    private static AppConfig configured(String name) {
        return new AppConfig(Map.of(AppConfig.MODEL_BASE_URL, "http://127.0.0.1:1/v1",
                AppConfig.MODEL_API_KEY, "k", "MODEL_PROVIDER", name));
    }

    private static Provider stub(String content) {
        return new Provider() {
            @Override
            public String name() {
                return "stub-provider";
            }

            @Override
            public ChatResponse chat(ChatRequest request) {
                return new ChatResponse(content, 10, 5);
            }
        };
    }

    @Test
    void timeoutDegradesToManualWithoutAdvancingStateAndWritesAudit() throws Exception {
        try (Db db = TestDb.open(temp)) {
            int[] calls = new int[]{0};
            Provider timeout = new Provider() {
                @Override
                public String name() {
                    return "stub-provider";
                }

                @Override
                public ChatResponse chat(ChatRequest request) {
                    calls[0]++;
                    throw new HttpTransport.TransportException("READ_TIMEOUT", "模拟超时");
                }
            };
            AppConfig config = configured("stub-provider");
            OpenAiCompatibleGateway gateway = new OpenAiCompatibleGateway(config,
                    new ProviderRegistry().register(timeout), db);
            ModelGateway.Outcome outcome = gateway.call(new ModelGateway.Request(
                    ModelGateway.CallType.EXTRACT, "REQ-DIRECT-AUDIT", "监护仪黑屏", Map.of(),
                    Map.of("required", List.of("symptom_code"))));
            assertEquals(ModelGateway.Status.DEGRADED, outcome.status());
            assertEquals(3, calls[0]);

            ExtractPipeline pipeline = new ExtractPipeline(gateway,
                    new ExtractGate(Set.of("SCR-BLACKSCREEN"), Set.of("CMP-SCREEN"), 0.6),
                    new FaultCardExtractor(Lexicon.load(Path.of("dictionaries"))), config, db);
            ExtractPipeline.Extraction extraction = pipeline.extract("监护仪黑屏", null, null, "REQ-DEGRADE");
            assertEquals("DEGRADED_MANUAL", extraction.card().source());
            assertTrue(extraction.card().isDegraded());
            assertEquals(0, db.orders.count(), "降级不产工单");
            assertEquals(6, calls[0], "两次模型调用各重试 3 次");
            assertEquals(1, db.modelCalls.list("REQ-DIRECT-AUDIT").size(), "网关直调单独留审计");
            assertEquals(1, db.modelCalls.list("REQ-DEGRADE").size(), "抽取管线单独留审计");
            assertTrue(db.incidents.listByRepair("REQ-DEGRADE").stream()
                    .anyMatch(i -> i.type().equals(Incident.MODEL_DEGRADED)));
        }
    }

    @Test
    void auditStoresHashesOnlyAndCanBeQueriedByRepairNo() throws Exception {
        try (Db db = TestDb.open(temp)) {
            AppConfig config = configured("stub-provider");
            OpenAiCompatibleGateway gateway = new OpenAiCompatibleGateway(config,
                    new ProviderRegistry().register(stub("{\"symptom_code\":\"SCR-BLACKSCREEN\",\"confidence\":0.9}")), db);
            ModelGateway.Request request = new ModelGateway.Request(ModelGateway.CallType.EXTRACT,
                    "REQ-AUDIT", "患者姓名张三的监护仪黑屏", Map.of("asset_code", "AST-1"),
                    Map.of("required", List.of("symptom_code", "confidence")));
            assertEquals(ModelGateway.Status.OK, gateway.call(request).status());
            var audit = db.modelCalls.list("REQ-AUDIT");
            assertEquals(1, audit.size());
            assertNull(audit.get(0).debugExcerpt(), "默认不落原文");
            assertNotNull(audit.get(0).inputHash());
            assertNotNull(audit.get(0).outputHash());
            assertEquals("fault-card-v3", audit.get(0).promptVersion());
            assertTrue(audit.get(0).validationResult().startsWith("OK"));
        }
    }

    @Test
    void providerSwitchKeepsBusinessBehavior() throws Exception {
        try (Db db = TestDb.open(temp)) {
            int[] first = new int[]{0};
            int[] second = new int[]{0};
            ProviderRegistry registry = new ProviderRegistry()
                    .register(new Provider() {
                        @Override public String name() { return "first"; }
                        @Override public ChatResponse chat(ChatRequest r) {
                            first[0]++;
                            return new ChatResponse("{\"symptom_code\":\"A\",\"confidence\":0.9}", 1, 1);
                        }
                    })
                    .register(new Provider() {
                        @Override public String name() { return "second"; }
                        @Override public ChatResponse chat(ChatRequest r) {
                            second[0]++;
                            return new ChatResponse("{\"symptom_code\":\"A\",\"confidence\":0.9}", 1, 1);
                        }
                    });
            OpenAiCompatibleGateway gateway = new OpenAiCompatibleGateway(configured("first"), registry, db);
            var req = new ModelGateway.Request(ModelGateway.CallType.EXTRACT, "REQ-SWITCH", "黑屏",
                    Map.of(), Map.of("required", List.of("symptom_code", "confidence")));
            assertEquals("A", gateway.call(req).data().get("symptom_code"));
            assertEquals(1, first[0]);

            gateway = new OpenAiCompatibleGateway(configured("second"), registry, db);
            assertEquals("A", gateway.call(req).data().get("symptom_code"));
            assertEquals(1, second[0]);
        }
    }
}
