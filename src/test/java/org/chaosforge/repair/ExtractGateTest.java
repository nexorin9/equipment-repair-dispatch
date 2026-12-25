package org.chaosforge.repair;

import org.chaosforge.repair.extract.ExtractGate;
import org.chaosforge.repair.json.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=23：表外值丢弃、低置信强制人工、空词表拦截、正常候选可采用。 */
class ExtractGateTest {

    private static final String OUTPUT = """
            {"symptom_code":"SCR-BLACKSCREEN","symptom_text":"黑屏",
             "component_candidates":["CMP-SCREEN","CMP-FAKE"],"confidence":0.9,
             "evidence_spans":[{"start":3,"end":5,"quote":"黑屏"}]}
            """;

    private static ExtractGate gate() {
        return new ExtractGate(Set.of("SCR-BLACKSCREEN"), Set.of("CMP-SCREEN"), 0.6);
    }

    @Test
    void outOfVocabCandidatesAreDroppedWithReason() {
        var outcome = gate().gate(JsonParser.object(OUTPUT), "监护仪黑屏");
        assertEquals(java.util.List.of("CMP-SCREEN"), outcome.card().componentCandidates());
        assertTrue(outcome.reasons().stream().anyMatch(r -> r.contains("表外")));
        assertEquals("ACCEPTED", outcome.card().gateResult());
    }

    @Test
    void lowConfidenceRequiresHumanAndEmptyVocabularyBlocksAll() {
        Map<String, Object> low = JsonParser.object(OUTPUT.replace("0.9", "0.3"));
        var manual = gate().gate(low, "监护仪黑屏");
        assertEquals("MANUAL_REQUIRED", manual.card().gateResult());
        assertTrue(manual.reasons().stream().anyMatch(r -> r.contains("低于阈值")));

        var blocked = new ExtractGate(Set.of(), Set.of(), 0.6).gate(JsonParser.object(OUTPUT), "监护仪黑屏");
        assertEquals("VOCAB_UNAVAILABLE", blocked.card().gateResult());
        assertTrue(blocked.card().componentCandidates().isEmpty());
    }

    @Test
    void degradedPathNeverClaimsModelOutput() {
        var degraded = gate().degraded("监护仪黑屏", "READ_TIMEOUT");
        assertTrue(degraded.card().isDegraded());
        assertEquals("DEGRADED_MANUAL", degraded.card().source());
    }
}
