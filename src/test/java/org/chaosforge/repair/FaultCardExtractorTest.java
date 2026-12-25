package org.chaosforge.repair;

import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.extract.Lexicon;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=22：正常 / 空文本 / 超长文本 / 无型号输入。 */
class FaultCardExtractorTest {

    private FaultCardExtractor extractor() throws Exception {
        return new FaultCardExtractor(Lexicon.load(Path.of("dictionaries")));
    }

    @Test
    void normalTextProducesLocatableEvidence() throws Exception {
        String raw = "ICU三床监护仪黑屏，屏幕没有显示";
        var card = extractor().extract(raw, "监护仪");
        assertNotNull(card.symptomText());
        assertFalse(card.evidenceSpans().isEmpty());
        for (var span : card.evidenceSpans()) {
            assertEquals(span.quote(), raw.substring(span.start(), span.end()));
        }
    }

    @Test
    void emptyAndLongInputsDoNotThrow() throws Exception {
        var empty = extractor().extract("", null);
        assertNotNull(empty);
        assertTrue(empty.evidenceSpans().isEmpty());
        var longCard = extractor().extract("监护仪黑屏 ".repeat(600), null);
        assertNotNull(longCard.reason());
    }

    @Test
    void missingModelStillUsesDeviceAndSymptomVocabulary() throws Exception {
        var card = extractor().extract("监护仪开机黑屏", "");
        assertFalse(card.deviceCandidates().isEmpty());
    }
}
