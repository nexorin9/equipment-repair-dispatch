package org.chaosforge.repair.extract;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.domain.Asset;
import org.chaosforge.repair.domain.FaultCard;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.model.ModelGateway;
import org.chaosforge.repair.store.Db;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 故障卡抽取管线：模型调用（若已配置）+ 枚举守门；模型不可达转人工，状态不被推进。
 * 未配置模型时走规则派生路径，来源显式标记 RULE_BASED，绝不冒充模型输出。
 */
public final class ExtractPipeline {

    public record Extraction(FaultCard card, List<String> reasons) {
    }

    private final ModelGateway gateway;
    private final ExtractGate gate;
    private final FaultCardExtractor rules;
    private final AppConfig config;
    private final Db db;

    public ExtractPipeline(ModelGateway gateway, ExtractGate gate, FaultCardExtractor rules,
                           AppConfig config, Db db) {
        this.gateway = gateway;
        this.gate = gate;
        this.rules = rules;
        this.config = config;
        this.db = db;
    }

    public static Map<String, Object> extractSchema() {
        Json.Obj span = Json.obj()
                .put("type", "object")
                .put("properties", Json.obj()
                        .put("start", Json.obj().put("type", "integer"))
                        .put("end", Json.obj().put("type", "integer"))
                        .put("quote", Json.obj().put("type", "string")));
        Json.Arr required = Json.arr();
        List.of("symptom_code", "symptom_text", "component_candidates", "evidence_spans",
                "confidence", "reason_category").forEach(required::add);
        return JsonParserMap(Json.obj()
                .put("title", "fault_card")
                .put("type", "object")
                .put("properties", Json.obj()
                        .put("symptom_code", Json.obj().put("type", "string"))
                        .put("symptom_text", Json.obj().put("type", "string"))
                        .put("component_candidates", Json.obj().put("type", "array"))
                        .put("priority_hint", Json.obj().put("type", "string"))
                        .put("outsource_hint", Json.obj().put("type", "boolean"))
                        .put("evidence_spans", Json.obj().put("type", "array").put("items", span))
                        .put("confidence", Json.obj().put("type", "number"))
                        .put("reason_category", Json.obj().put("type", "string")))
                .put("required", required));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> JsonParserMap(Json.Obj obj) {
        return (Map<String, Object>) org.chaosforge.repair.json.JsonParser.parse(obj.toString());
    }

    public Extraction extract(String rawText, String assetHint, Asset asset, String repairNo) {
        String text = rawText == null ? "" : rawText;
        int max = Math.max(200, config.yamlInt("extract.maxTextChars", 4000));
        if (text.length() > max) {
            text = text.substring(0, max);
        }
        if (text.isBlank()) {
            return new Extraction(FaultCard.manual(rawText, "EMPTY_INPUT"), List.of("原话为空，转人工录入"));
        }
        if (!gateway.configured()) {
            FaultCard card = ruleCard(text, assetHint);
            return new Extraction(card, List.of("模型未配置：规则派生候选，非模型输出，仍须医工确认"));
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("asset_code", asset == null ? "" : asset.assetCode());
        variables.put("model_code", asset == null ? "" : asset.modelCode());
        variables.put("service_contract_no", asset == null ? "" : asset.serviceContractNo());
        FaultCard ruleCard = ruleCard(text, assetHint);
        variables.put("symptom_candidates", ruleCard.symptomCode() == null ? List.of() : List.of(ruleCard.symptomCode()));
        variables.put("component_candidates", ruleCard.componentCandidates());
        ModelGateway.Outcome outcome = gateway.call(new ModelGateway.Request(
                ModelGateway.CallType.EXTRACT, repairNo, text, variables, extractSchema()));
        if (!outcome.ok()) {
            ExtractGate.GateOutcome degraded = gate.degraded(text, outcome.error().message());
            if (db != null) {
                db.events.append(repairNo, "extract", "system", "MODEL_DEGRADED",
                        outcome.error().message() + "；状态未推进");
                db.incidents.save(Incident.create("INC-" + java.util.UUID.randomUUID().toString().substring(0, 12),
                        repairNo, "extract", Incident.MODEL_DEGRADED, outcome.error().message()));
            }
            return new Extraction(degraded.card(), degraded.reasons());
        }
        ExtractGate.GateOutcome gated = gate.gate(outcome.data(), text);
        if (db != null) {
            db.events.append(repairNo, "extract", "system", "GATE_RESULT",
                    gated.card().gateResult() + " :: " + String.join("；", gated.reasons()));
        }
        return new Extraction(gated.card(), gated.reasons());
    }

    private FaultCard ruleCard(String text, String assetHint) {
        FaultCardExtractor.FaultCard rule = rules.extract(text, assetHint);
        List<FaultCard.EvidenceSpan> spans = rule.evidenceSpans().stream()
                .map(e -> new FaultCard.EvidenceSpan(e.start(), e.end(), e.quote(), e.kind()))
                .collect(Collectors.toList());
        return new FaultCard(rule.symptomCode(), rule.symptomText(),
                rule.componentCandidates().stream().map(FaultCardExtractor.ComponentCandidate::componentCode)
                        .collect(Collectors.toList()),
                null, null, spans, rule.confidence(), rule.reason(), "RULE_BASED", "RULE_BASED", text);
    }
}
