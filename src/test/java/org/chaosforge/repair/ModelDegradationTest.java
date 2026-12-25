package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.extract.ExtractGate;
import org.chaosforge.repair.extract.ExtractPipeline;
import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.extract.Lexicon;
import org.chaosforge.repair.model.OpenAiCompatibleGateway;
import org.chaosforge.repair.model.Provider;
import org.chaosforge.repair.model.ProviderRegistry;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=19：超时耗尽后转人工，状态不推进，401 不重试。 */
class ModelDegradationTest {

    @TempDir
    Path temp;

    @Test
    void timeoutDegradesWithoutAdvancingState() throws Exception {
        try (Db db = TestDb.open(temp)) {
            int[] calls = {0};
            Provider timeout = new Provider() {
                @Override public String name() { return "timeout"; }
                @Override public ChatResponse chat(ChatRequest r) {
                    calls[0]++;
                    throw new HttpTransport.TransportException("READ_TIMEOUT", "模拟读超时");
                }
            };
            AppConfig config = new AppConfig(Map.of(AppConfig.MODEL_BASE_URL, "http://127.0.0.1:1/v1",
                    AppConfig.MODEL_API_KEY, "k", "MODEL_PROVIDER", "timeout"));
            var gateway = new OpenAiCompatibleGateway(config, new ProviderRegistry().register(timeout), db);
            var pipeline = new ExtractPipeline(gateway,
                    new ExtractGate(Set.of("SCR-BLACKSCREEN"), Set.of("CMP-SCREEN"), 0.6),
                    new FaultCardExtractor(Lexicon.load(Path.of("dictionaries"))), config, db);
            var extraction = pipeline.extract("监护仪黑屏", null, null, "REQ-DEGRADE2");
            assertEquals("DEGRADED_MANUAL", extraction.card().source());
            assertEquals(0, db.orders.count());
            assertEquals(3, calls[0]);
            assertTrue(db.incidents.listByRepair("REQ-DEGRADE2").stream()
                    .anyMatch(i -> i.type().equals(Incident.MODEL_DEGRADED)));
        }
    }
}
