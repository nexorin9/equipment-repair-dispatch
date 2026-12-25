package org.chaosforge.repair;

import org.chaosforge.repair.extract.ReasonClassifier;
import org.chaosforge.repair.model.ModelGateway;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** task.json id=24：四类超时原因、三档退回建议；低置信只给人工建议，不自动生效。 */
class ReasonClassifierTest {

    private static final class StubGateway implements ModelGateway {
        private final boolean configured;
        private final Map<String, Object> timeoutData;
        private final Map<String, Object> adviceData;
        private int calls;

        StubGateway(boolean configured, Map<String, Object> timeoutData, Map<String, Object> adviceData) {
            this.configured = configured;
            this.timeoutData = timeoutData;
            this.adviceData = adviceData;
        }

        @Override
        public boolean configured() {
            return configured;
        }

        @Override
        public Outcome call(Request request) {
            calls++;
            Map<String, Object> data = request.type() == CallType.TIMEOUT_REASON ? timeoutData : adviceData;
            return new Outcome(Status.OK, data, null, 1, "MR-TEST");
        }

        int calls() {
            return calls;
        }
    }

    private static Map<String, Object> data(String key, String value, double confidence, String extraKey, String extra) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(key, value);
        map.put(extraKey, extra);
        map.put("confidence", confidence);
        return map;
    }

    @Test
    void rulePathClassifiesFourTimeoutReasonsAndThreeReturnActions() {
        StubGateway gateway = new StubGateway(false, Map.of(), Map.of());
        ReasonClassifier classifier = new ReasonClassifier(gateway);

        assertEquals("备件缺货", classifier.classifyTimeout(null, "", "配件缺货，等待到货").category());
        assertEquals("找不到人", classifier.classifyTimeout(null, "工程师未接单", "").category());
        assertEquals("在别的单上", classifier.classifyTimeout(null, "", "先在别的单上处理").category());
        assertEquals("型号停产", classifier.classifyTimeout(null, "", "型号停产，需替换").category());

        assertEquals("换机", classifier.adviseReturn(null, "多次返修无效，建议换机").action());
        assertEquals("转外委", classifier.adviseReturn(null, "需厂家处理，转外委").action());
        assertEquals("返修", classifier.adviseReturn(null, "重新返修后再验收").action());
        assertEquals(0, gateway.calls(), "未配置模型时走规则路径，不发起模型调用");
    }

    @Test
    void lowConfidenceModelAdviceBecomesManualAndNeverAutoApplies() {
        StubGateway gateway = new StubGateway(true,
                data("category", "备件缺货", 0.3, "evidence_quote", "配件缺货"),
                data("action", "换机", 0.3, "evidence_quote", "建议换机"));
        ReasonClassifier classifier = new ReasonClassifier(gateway);

        ReasonClassifier.Classification c = classifier.classifyTimeout(null, "", "配件缺货");
        assertEquals("人工确认", c.category());
        assertEquals(0.3, c.confidence());
        assertEquals("MODEL", c.source());

        ReasonClassifier.Advice a = classifier.adviseReturn(null, "建议换机");
        assertEquals("人工确认", a.action());
        assertEquals(0.3, a.confidence());
        assertEquals("MODEL", a.source());

        assertEquals(2, gateway.calls());
        assertFalse("人工确认".equals("备件缺货"), "低置信不自动采用模型结论");
    }
}
