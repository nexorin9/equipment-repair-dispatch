package org.chaosforge.repair.domain;

import org.chaosforge.repair.json.Json;

import java.util.List;

/**
 * 结构化故障卡。模型输出与规则兜底都遵守同一字段形状；表外枚举值由守门层丢弃。
 */
public record FaultCard(
        String symptomCode,
        String symptomText,
        List<String> componentCandidates,
        String priorityHint,
        String outsourceHint,
        List<EvidenceSpan> evidenceSpans,
        double confidence,
        String reasonCategory,
        String source,
        String gateResult,
        String rawText) {

    public record EvidenceSpan(int start, int end, String quote, String note) {
    }

    public static FaultCard manual(String rawText, String reason) {
        return new FaultCard(null, null, List.of(), null, null, List.of(), 0.0,
                reason == null ? "MANUAL_INPUT" : reason, "DEGRADED_MANUAL", "MANUAL_REQUIRED", rawText);
    }

    public boolean isDegraded() {
        return "DEGRADED_MANUAL".equals(source) || "MANUAL_REQUIRED".equals(gateResult);
    }

    public Json.Obj toJson() {
        Json.Arr candidates = Json.arr();
        componentCandidates.forEach(candidates::add);
        Json.Arr spans = Json.arr();
        for (EvidenceSpan s : evidenceSpans()) {
            spans.add(Json.obj()
                    .put("start", s.start())
                    .put("end", s.end())
                    .put("quote", s.quote())
                    .put("note", s.note()));
        }
        return Json.obj()
                .put("symptom_code", symptomCode)
                .put("symptom_text", symptomText)
                .put("component_candidates", candidates)
                .put("priority_hint", priorityHint)
                .put("outsource_hint", outsourceHint)
                .put("evidence_spans", spans)
                .put("confidence", confidence)
                .put("reason_category", reasonCategory)
                .put("source", source)
                .put("gate_result", gateResult);
    }
}
