package org.chaosforge.repair.extract;

import org.chaosforge.repair.domain.FaultCard;
import org.chaosforge.repair.model.ModelGateway;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 超时原因归类与验收退回建议：只给建议，不改状态、不触发回写；低置信转人工。 */
public final class ReasonClassifier {

    public record Classification(String category, String evidenceQuote, double confidence, String source) {
    }

    public record Advice(String action, String reason, String evidenceQuote, double confidence, String source) {
    }

    private final ModelGateway gateway;

    public ReasonClassifier(ModelGateway gateway) {
        this.gateway = gateway;
    }

    public Classification classifyTimeout(FaultCard card, String timeline, String engineerNote) {
        if (gateway.configured()) {
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("fault_card", card == null ? "{}" : card.toJson().toString());
            vars.put("timeline", timeline);
            vars.put("engineer_note", engineerNote);
            ModelGateway.Outcome outcome = gateway.call(new ModelGateway.Request(
                    ModelGateway.CallType.TIMEOUT_REASON, null, engineerNote, vars, schema(
                            List.of("category", "evidence_quote", "confidence"), "timeout_reason")));
            if (outcome.ok()) {
                String category = String.valueOf(outcome.data().get("category"));
                double confidence = number(outcome.data().get("confidence"));
                return new Classification(confidence < 0.6 ? "人工确认" : category,
                        String.valueOf(outcome.data().get("evidence_quote")), confidence, "MODEL");
            }
        }
        String text = (engineerNote == null ? "" : engineerNote) + " " + (timeline == null ? "" : timeline);
        String category = ruleCategory(text);
        return new Classification(category, firstClause(engineerNote), category.equals("人工确认") ? 0.3 : 0.7, "RULE");
    }

    public Advice adviseReturn(FaultCard card, String disposalNote) {
        if (gateway.configured()) {
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("fault_card", card == null ? "{}" : card.toJson().toString());
            vars.put("disposal_note", disposalNote);
            ModelGateway.Outcome outcome = gateway.call(new ModelGateway.Request(
                    ModelGateway.CallType.RETURN_ADVICE, null, disposalNote, vars, schema(
                            List.of("action", "reason", "evidence_quote", "confidence"), "return_advice")));
            if (outcome.ok()) {
                double confidence = number(outcome.data().get("confidence"));
                String action = String.valueOf(outcome.data().get("action"));
                if (!List.of("返修", "换机", "转外委").contains(action)) {
                    action = "人工确认";
                }
                return new Advice(confidence < 0.6 ? "人工确认" : action,
                        String.valueOf(outcome.data().get("reason")),
                        String.valueOf(outcome.data().get("evidence_quote")), confidence, "MODEL");
            }
        }
        String text = disposalNote == null ? "" : disposalNote;
        String action = text.contains("换机") ? "换机" : text.contains("厂家") || text.contains("外委") ? "转外委"
                : text.contains("返修") || text.contains("重新") ? "返修" : "人工确认";
        return new Advice(action, "规则匹配：" + action, firstClause(text), action.equals("人工确认") ? 0.3 : 0.7, "RULE");
    }

    private static String ruleCategory(String text) {
        if (text.contains("备件") || text.contains("配件") || text.contains("缺货")) {
            return "备件缺货";
        }
        if (text.contains("找不到人") || text.contains("未接单") || text.contains("无人")) {
            return "找不到人";
        }
        if (text.contains("另一单") || text.contains("其他单") || text.contains("别的单")) {
            return "在别的单上";
        }
        if (text.contains("停产") || text.contains("型号淘汰")) {
            return "型号停产";
        }
        return "人工确认";
    }

    private static double number(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static String firstClause(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String[] parts = text.split("[。；;，,]");
        return parts[0].length() > 60 ? parts[0].substring(0, 60) : parts[0];
    }

    private static Map<String, Object> schema(List<String> required, String title) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("title", title);
        schema.put("type", "object");
        schema.put("properties", Map.of("category", Map.of("type", "string"),
                "action", Map.of("type", "string"),
                "reason", Map.of("type", "string"),
                "evidence_quote", Map.of("type", "string"),
                "confidence", Map.of("type", "number")));
        schema.put("required", required);
        return schema;
    }
}
