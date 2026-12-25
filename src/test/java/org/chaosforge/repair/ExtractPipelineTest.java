package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.domain.FaultCard;
import org.chaosforge.repair.extract.ExtractGate;
import org.chaosforge.repair.extract.ExtractPipeline;
import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.extract.Lexicon;
import org.chaosforge.repair.extract.ReasonClassifier;
import org.chaosforge.repair.model.ModelGateway;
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

class ExtractPipelineTest {

    @TempDir
    Path temp;

    private static ExtractGate gate() {
        return new ExtractGate(Set.of("SCR-BLACKSCREEN", "SCR-ALARM"),
                Set.of("CMP-SCREEN", "CMP-POWER"), 0.6);
    }

    private static FaultCardExtractor rules() throws Exception {
        return new FaultCardExtractor(Lexicon.load(Path.of("dictionaries")));
    }

    private static ModelGateway model(String content) {
        Provider provider = new Provider() {
            @Override public String name() { return "stub"; }
            @Override public ChatResponse chat(ChatRequest request) {
                return new ChatResponse(content, 1, 1);
            }
        };
        AppConfig config = new AppConfig(Map.of(AppConfig.MODEL_BASE_URL, "http://localhost/v1",
                AppConfig.MODEL_API_KEY, "k", "MODEL_PROVIDER", "stub"));
        return new org.chaosforge.repair.model.OpenAiCompatibleGateway(config,
                new ProviderRegistry().register(provider), null);
    }

    @Test
    void normalEmptyLongAndMissingModelInputs() throws Exception {
        try (Db db = TestDb.open(temp)) {
            ExtractPipeline pipeline = new ExtractPipeline(
                    new org.chaosforge.repair.model.OpenAiCompatibleGateway(new AppConfig(Map.of()),
                            new HttpTransport(), db),
                    gate(), rules(), new AppConfig(Map.of()), db);
            FaultCard normal = pipeline.extract("监护仪黑屏，屏幕无显示", "监护仪", null, "REQ-1").card();
            assertNotNull(normal.symptomText());
            assertFalse(normal.evidenceSpans().isEmpty());
            assertEquals("RULE_BASED", normal.source());

            FaultCard empty = pipeline.extract("", null, null, "REQ-2").card();
            assertTrue(empty.isDegraded());

            String longText = "监护仪黑屏 ".repeat(500);
            FaultCard longCard = pipeline.extract(longText, null, null, "REQ-3").card();
            assertNotNull(longCard.symptomText());
        }
    }

    @Test
    void gateDropsOutOfVocabValuesLowConfidenceAndEmptyVocab() {
        String raw = "监护仪黑屏";
        String validJson = """
                {"symptom_code":"SCR-BLACKSCREEN","symptom_text":"黑屏",
                 "component_candidates":["CMP-SCREEN","CMP-FAKE"],"confidence":0.9,
                 "evidence_spans":[{"start":3,"end":5,"quote":"黑屏"}]}
                """;
        ExtractGate.GateOutcome gated = gate().gate(org.chaosforge.repair.json.JsonParser.object(validJson), raw);
        assertEquals(List.of("CMP-SCREEN"), gated.card().componentCandidates());
        assertTrue(gated.reasons().stream().anyMatch(r -> r.contains("表外")));
        assertEquals(1, gated.card().evidenceSpans().size());

        Map<String, Object> low = org.chaosforge.repair.json.JsonParser.object(validJson.replace("0.9", "0.3"));
        assertEquals("MANUAL_REQUIRED", gate().gate(low, raw).card().gateResult());

        ExtractGate.GateOutcome noVocab = new ExtractGate(Set.of(), Set.of(), 0.6)
                .gate(org.chaosforge.repair.json.JsonParser.object(validJson), raw);
        assertEquals("VOCAB_UNAVAILABLE", noVocab.card().gateResult());
        assertTrue(noVocab.card().componentCandidates().isEmpty());
    }

    @Test
    void evidenceSpanNotInRawTextIsDropped() {
        Map<String, Object> output = org.chaosforge.repair.json.JsonParser.object("""
                {"symptom_code":"SCR-BLACKSCREEN","confidence":0.9,
                 "evidence_spans":[{"start":0,"end":3,"quote":"编造原文"}]}
                """);
        ExtractGate.GateOutcome outcome = gate().gate(output, "监护仪黑屏");
        assertTrue(outcome.card().evidenceSpans().isEmpty());
        assertTrue(outcome.reasons().stream().anyMatch(r -> r.contains("证据跨度")));
    }

    @Test
    void timeoutReasonsAndReturnAdviceHaveSamplesWithoutStateChange() throws Exception {
        ReasonClassifier classifier = new ReasonClassifier(model("{}"));
        assertEquals("备件缺货", classifier.classifyTimeout(null, "", "等备件，缺货三天").category());
        assertEquals("找不到人", classifier.classifyTimeout(null, "", "找不到人接单").category());
        assertEquals("在别的单上", classifier.classifyTimeout(null, "", "工程师在别的单上").category());
        assertEquals("型号停产", classifier.classifyTimeout(null, "", "型号停产无法采购").category());
        assertEquals("换机", classifier.adviseReturn(null, "建议换机").action());
        assertEquals("转外委", classifier.adviseReturn(null, "联系厂家转外委").action());
        assertEquals("返修", classifier.adviseReturn(null, "返修后复测").action());
        assertEquals("人工确认", classifier.adviseReturn(null, "").action());
    }
}
