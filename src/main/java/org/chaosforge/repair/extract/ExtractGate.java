package org.chaosforge.repair.extract;

import org.chaosforge.repair.domain.FaultCard;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 枚举守门 + 低置信强制人工：模型输出不是结论。
 * 表外值丢弃并记原因；证据跨度必须能在原文精确切片；词表为空时全部拦截。
 */
public final class ExtractGate {

    public record GateOutcome(FaultCard card, List<String> reasons) {
    }

    private final Set<String> symptomCodes;
    private final Set<String> componentCodes;
    private final double threshold;

    public ExtractGate(Set<String> symptomCodes, Set<String> componentCodes, double threshold) {
        this.symptomCodes = new LinkedHashSet<>(symptomCodes);
        this.componentCodes = new LinkedHashSet<>(componentCodes);
        this.threshold = threshold;
    }

    @SuppressWarnings("unchecked")
    public GateOutcome gate(Map<String, Object> output, String rawText) {
        List<String> reasons = new ArrayList<>();
        if (symptomCodes.isEmpty() || componentCodes.isEmpty()) {
            reasons.add("词表不可用：症状码或部件码为空，不放行任何模型候选");
            FaultCard blocked = new FaultCard(null, null, List.of(), null, null, List.of(), 0.0,
                    "VOCAB_UNAVAILABLE", "MODEL_CANDIDATE", "VOCAB_UNAVAILABLE", rawText);
            return new GateOutcome(blocked, reasons);
        }
        String symptomCode = str(output.get("symptom_code"));
        String symptomText = str(output.get("symptom_text"));
        if (symptomCode != null && !symptomCodes.contains(symptomCode)) {
            reasons.add("表外现象码 " + symptomCode + " 已丢弃");
            symptomCode = null;
        }
        List<String> components = new ArrayList<>();
        Object rawComponents = output.get("component_candidates");
        if (rawComponents instanceof List<?> list) {
            for (Object item : list) {
                String code = str(item);
                if (code == null) {
                    continue;
                }
                if (componentCodes.contains(code)) {
                    components.add(code);
                } else {
                    reasons.add("表外部件候选 " + code + " 已丢弃");
                }
            }
        }
        List<FaultCard.EvidenceSpan> spans = new ArrayList<>();
        Object rawSpans = output.get("evidence_spans");
        if (rawSpans instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> span)) {
                    reasons.add("证据跨度格式错误，已丢弃");
                    continue;
                }
                int start = number(span.get("start"));
                int end = number(span.get("end"));
                String quote = str(span.get("quote"));
                if (rawText != null && start >= 0 && end >= start && end <= rawText.length()
                        && quote != null && rawText.substring(start, end).equals(quote)) {
                    spans.add(new FaultCard.EvidenceSpan(start, end, quote, str(span.get("note"))));
                } else {
                    reasons.add("证据跨度无法在原文定位（start=" + start + ", end=" + end + "），已丢弃");
                }
            }
        }
        double confidence = output.get("confidence") instanceof Number n ? n.doubleValue() : 0.0;
        String gateResult = confidence < threshold ? "MANUAL_REQUIRED" : "ACCEPTED";
        if (confidence < threshold) {
            reasons.add("置信度 " + confidence + " 低于阈值 " + threshold + "，整组候选仅供人工参考，不提供一键采用");
        }
        FaultCard card = new FaultCard(symptomCode, symptomText, components,
                str(output.get("priority_hint")),
                output.get("outsource_hint") instanceof Boolean b ? b.toString() : str(output.get("outsource_hint")),
                spans, confidence, str(output.get("reason_category")), "MODEL_CANDIDATE", gateResult, rawText);
        return new GateOutcome(card, reasons);
    }

    public GateOutcome degraded(String rawText, String reason) {
        List<String> reasons = new ArrayList<>();
        reasons.add("模型不可用，已转人工录入：" + reason);
        return new GateOutcome(FaultCard.manual(rawText, "DEGRADED_MANUAL"), reasons);
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int number(Object value) {
        return value instanceof Number n ? n.intValue() : -1;
    }
}
