package org.chaosforge.repair.intake;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.config.RuleBook;
import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.ledger.LedgerClient;
import org.chaosforge.repair.rules.PriorityJudge;
import org.chaosforge.repair.store.WorkStore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 纵切：一句报修原话 → 故障卡 + 优先级 + 依据 → 落库 → 落产物。
 *
 * <p>判定链全部可回溯：现象与部件来自词表命中（附原文位置），优先级来自
 * config/rules.yaml 的优先级规则（附文号 + 条款 + 原文引用），合规检查项来自
 * 规范义务索引（真实语料判定结果）。
 */
public final class IntakeService {

    /** 投递目录里的一条报修。 */
    public record RepairRequest(String repairNo, String assetHint, String rawText, String reportedAt, Path source) {
    }

    /** 资产解析结果。 */
    public record AssetResolution(String status, String detail, List<LedgerClient.Asset> candidates) {
    }

    /** 一条报修的处理结果。 */
    public record IntakeResult(RepairRequest request, FaultCardExtractor.FaultCard card,
                                AssetResolution asset, PriorityJudge.Decision priority,
                                List<WorkStore.BasisRow> checks, List<WorkStore.BasisRow> manualChecks,
                                String state, String nextAction, Path faultCardFile) {
    }

    private final AppConfig config;
    private final RuleBook rules;
    private final FaultCardExtractor extractor;
    private final PriorityJudge priorityJudge;
    private final WorkStore store;

    public IntakeService(AppConfig config, RuleBook rules, FaultCardExtractor extractor, PriorityJudge priorityJudge,
                          WorkStore store) {
        this.config = config;
        this.rules = rules;
        this.extractor = extractor;
        this.priorityJudge = priorityJudge;
        this.store = store;
    }

    /** 解析投递目录里的报修文件。 */
    public static RepairRequest parseRequest(Path file) throws IOException {
        List<String> lines = readLines(file);
        Map<String, String> head = new LinkedHashMap<>();
        List<String> body = new ArrayList<>();
        boolean inRaw = false;
        for (String line : lines) {
            String s = line.strip();
            if (s.startsWith("#")) {
                continue;
            }
            if (!inRaw && s.startsWith("RAW_TEXT:")) {
                inRaw = true;
                String rest = s.substring("RAW_TEXT:".length()).strip();
                if (!rest.isEmpty()) {
                    body.add(rest);
                }
                continue;
            }
            if (!inRaw) {
                int idx = s.indexOf(':');
                if (idx > 0) {
                    head.put(s.substring(0, idx).strip().toUpperCase(), s.substring(idx + 1).strip());
                }
            } else {
                body.add(line.strip());
            }
        }
        String rawText = String.join("\n", body).strip();
        String assetHint = head.getOrDefault("ASSET_HINT", "");
        String reportedAt = head.getOrDefault("REPORTED_AT", LocalDateTime.now().toString());
        String repairNo = head.get("REPAIR_NO");
        if (repairNo == null || repairNo.isBlank()) {
            repairNo = generateRepairNo(assetHint, rawText);
        }
        return new RepairRequest(repairNo, assetHint, rawText, reportedAt, file);
    }

    /**
     * 读投递文件：UTF-8 优先，失败回退 GB18030（院内系统导出常见 GBK）。
     */
    private static List<String> readLines(Path file) throws IOException {
        byte[] raw = Files.readAllBytes(file);
        for (java.nio.charset.Charset cs : new java.nio.charset.Charset[]{
                StandardCharsets.UTF_8, java.nio.charset.Charset.forName("GB18030")}) {
            try {
                var dec = cs.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
                String text = dec.decode(java.nio.ByteBuffer.wrap(raw)).toString();
                return text.lines().toList();
            } catch (Exception ignored) {
                // 换下一个字符集
            }
        }
        return Files.readAllLines(file, StandardCharsets.UTF_8);
    }

    /**
     * 工单号：由「资产指代 + 原话」派生，重复投递同一句原话得到同一单号（幂等前提）。
     */
    public static String generateRepairNo(String assetHint, String rawText) {
        String digest = sha256((assetHint == null ? "" : assetHint) + "|" + rawText);
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder("REQ-");
        for (int i = 0; i < 8; i++) {
            sb.append(alphabet.charAt(Integer.parseInt(digest.substring(i * 2, i * 2 + 2), 16) % alphabet.length()));
        }
        return sb.toString();
    }

    /** 幂等键：sha256(asset_code|reported_at)（见 spec.md 的字段规范）。 */
    public static String idempotencyKey(String assetCode, String reportedAt) {
        return sha256((assetCode == null ? "" : assetCode) + "|" + (reportedAt == null ? "" : reportedAt));
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("计算 SHA-256 失败：" + e.getMessage(), e);
        }
    }

    /** 处理一条报修：解析资产 → 抽故障卡 → 定优先级 → 取合规检查项 → 落库 → 落产物。 */
    public IntakeResult handle(RepairRequest req) throws IOException {
        FaultCardExtractor.FaultCard card = extractor.extract(req.rawText(), req.assetHint());
        AssetResolution asset = resolveAsset(req, card);

        String tier = "unknown";
        String deviceCode = "";
        String deviceName = "";
        if (!card.deviceCandidates().isEmpty()) {
            var d = card.deviceCandidates().get(0);
            tier = d.tier();
            deviceCode = d.deviceCode();
            deviceName = d.deviceName();
        }
        PriorityJudge.Decision priority = priorityJudge.decide(tier, card.symptomCode());

        List<WorkStore.BasisRow> checks = store.applicableChecks();
        List<WorkStore.BasisRow> manual = store.manualChecks();

        String state = "dispatched";
        String nextAction = "医工确认故障卡后派单给当班工程师；确认前不写资产台账";
        if ("ambiguous".equals(asset.status()) || "not_found".equals(asset.status())) {
            state = "pending_dispatch";
            nextAction = "资产歧义/未命中：须医工选定资产后再派单（选定前不启动工单）";
        } else if ("ledger_unavailable".equals(asset.status())) {
            nextAction = "台账不可达：资产未校验，派单后须人工复核资产编码；不得视为已核对";
        }

        String cardJson = Json.obj()
                .put("symptom_code", card.symptomCode())
                .put("symptom_text", card.symptomText())
                .put("device_candidates", card.deviceCandidates().stream().map(d -> Json.obj()
                        .put("device_code", d.deviceCode())
                        .put("device_name", d.deviceName())
                        .put("tier", d.tier())
                        .put("matched_alias", d.matchedAlias())
                        .put("source", "词表命中")).toList())
                .put("component_candidates", card.componentCandidates().stream().map(c -> Json.obj()
                        .put("component_code", c.componentCode())
                        .put("name", c.name())
                        .put("source", c.source())
                        .put("matched_term", c.matchedTerm())).toList())
                .put("evidence_spans", card.evidenceSpans().stream().map(e -> Json.obj()
                        .put("start", e.start())
                        .put("end", e.end())
                        .put("quote", e.quote())
                        .put("kind", e.kind())).toList())
                .put("confidence", card.confidence())
                .put("confidence_source", card.confidenceSource())
                .put("reason", card.reason())
                .toPretty();

        store.saveOrder(new WorkStore.RepairOrder(req.repairNo(), req.reportedAt(),
                req.source().getFileName().toString(), req.assetHint(), deviceCode, deviceName, tier,
                card.symptomCode(), card.symptomText(), priority.priority(), state, cardJson,
                priority.basisDocNo(), priority.basisClauseRef(), LocalDateTime.now().toString()));
        store.appendEvent(req.repairNo(), "intake", "cli", "parsed",
                "现象=" + card.symptomCode() + " 优先级=" + priority.priority() + " 依据=" + priority.basisDocNo() + "/" + priority.basisClauseRef());

        Json.Obj doc = Json.obj()
                .put("repair_no", req.repairNo())
                .put("reported_at", req.reportedAt())
                .put("source_file", req.source().getFileName().toString())
                .put("asset_hint", req.assetHint())
                .put("raw_text", req.rawText())
                .put("asset_resolution", Json.obj()
                        .put("status", asset.status())
                        .put("detail", asset.detail())
                        .put("candidates", asset.candidates().stream().map(a -> Json.obj()
                                .put("asset_code", a.assetCode())
                                .put("asset_name", a.assetName())
                                .put("dept_name", a.deptName())
                                .put("install_site", a.installSite())
                                .put("status", a.status())).toList()))
                .put("fault_card", Json.obj()
                        .put("symptom_code", card.symptomCode())
                        .put("symptom_text", card.symptomText())
                        .put("component_candidates", card.componentCandidates().stream().map(c -> Json.obj()
                                .put("component_code", c.componentCode())
                                .put("name", c.name())
                                .put("source", c.source())).toList())
                        .put("evidence_spans", card.evidenceSpans().stream().map(e -> Json.obj()
                                .put("start", e.start())
                                .put("end", e.end())
                                .put("quote", e.quote())
                                .put("kind", e.kind())).toList())
                        .put("confidence", card.confidence())
                        .put("confidence_source", card.confidenceSource())
                        .put("reason", card.reason()))
                .put("priority", Json.obj()
                        .put("level", priority.priority())
                        .put("rule_id", priority.ruleId())
                        .put("rule_label", priority.ruleLabel())
                        .put("sla_minutes", priority.slaMinutes())
                        .put("sla_source", priority.slaSource())
                        .put("reason", priority.reason())
                        .put("basis", Json.obj()
                                .put("doc_no", priority.basisDocNo())
                                .put("clause_ref", priority.basisClauseRef())
                                .put("quote", priority.basisQuote())
                                .put("source_file", priority.basisSourceFile())))
                .put("compliance_checks", checks.stream().map(c -> Json.obj()
                        .put("doc_no", c.docNo())
                        .put("clause_ref", c.clauseRef())
                        .put("duty", c.duty())
                        .put("requirement", requirement(c.duty()))
                        .put("source_file", c.sourceFile())).toList())
                .put("manual_confirmations", manual.stream().map(c -> Json.obj()
                        .put("doc_no", c.docNo())
                        .put("clause_ref", c.clauseRef())
                        .put("duty", c.duty())
                        .put("source_file", c.sourceFile())).toList())
                .put("idempotency_key", idempotencyKey(deviceCode, req.reportedAt()))
                .put("state", state)
                .put("next_action", nextAction)
                .put("rules_version", rules.version());

        Path outDir = config.ensureOutDir();
        Path file = outDir.resolve("fault-card-" + req.repairNo() + ".json");
        Files.writeString(file, doc.toPretty(), StandardCharsets.UTF_8);

        return new IntakeResult(req, card, asset, priority, checks, manual, state, nextAction, file);
    }

    private String requirement(String duty) {
        RuleBook.ComplianceRule r = rules.complianceFor(duty);
        return r == null ? "" : r.requirement();
    }

    /** 资产解析：台账可达时以台账为准（歧义不猜）；不可达时显式标注未校验。 */
    private AssetResolution resolveAsset(RepairRequest req, FaultCardExtractor.FaultCard card) {
        String baseUrl = config.get(AppConfig.EQUIPMENT_BASE_URL);
        if (baseUrl == null || baseUrl.isBlank()) {
            return new AssetResolution("ledger_unavailable",
                    "未配置 EQUIPMENT_BASE_URL：资产未校验（不是「已核对」）；设备类别来自词表命中",
                    List.of());
        }
        try {
            List<LedgerClient.Asset> assets = new LedgerClient(baseUrl, config.get(AppConfig.EQUIPMENT_TOKEN)).listAssets();
            List<LedgerClient.Asset> hits = new ArrayList<>();
            for (LedgerClient.Asset a : assets) {
                if (matches(req.assetHint(), a)) {
                    hits.add(a);
                }
            }
            if (hits.size() == 1) {
                return new AssetResolution("resolved_from_ledger", "台账唯一命中", hits);
            }
            if (hits.isEmpty()) {
                return new AssetResolution("not_found", "台账未命中该资产指代", List.of());
            }
            return new AssetResolution("ambiguous", "台账命中 " + hits.size() + " 台资产，须人工选定（选定前不启动工单）", hits);
        } catch (LedgerClient.LedgerException e) {
            return new AssetResolution("ledger_unavailable", e.getMessage(), List.of());
        }
    }

    private boolean matches(String assetHint, LedgerClient.Asset a) {
        if (assetHint == null || assetHint.isBlank()) {
            return false;
        }
        for (String token : assetHint.split("[\\s,，、]+")) {
            if (token.isBlank()) {
                continue;
            }
            if (token.equals(a.assetCode()) || token.equals(a.installSite())
                    || (a.assetName() != null && token.equals(a.assetName()))) {
                return true;
            }
        }
        return false;
    }
}
