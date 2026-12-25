package org.chaosforge.repair.extract;

import java.util.ArrayList;
import java.util.List;

/**
 * 故障卡抽取：一句报修原话 → 现象 + 部件候选 + 证据句。
 *
 * <p>本轮全部走词表命中（可复核、可解释）；模型抽取留待后续任务接入
 * {@code ModelGateway}，两条路径的产物字段一致，来源标记不同（词表命中 / 模型建议）。
 */
public final class FaultCardExtractor {

    /** 证据句：原文中的位置与原话。 */
    public record Evidence(int start, int end, String quote, String kind) {
    }

    /** 部件候选。 */
    public record ComponentCandidate(String componentCode, String name, String source, String matchedTerm) {
    }

    /** 设备候选。 */
    public record DeviceCandidate(String deviceCode, String deviceName, String tier, String matchedAlias) {
    }

    /** 故障卡。 */
    public record FaultCard(String symptomCode, String symptomText, List<ComponentCandidate> componentCandidates,
                            List<DeviceCandidate> deviceCandidates, String tier, List<Evidence> evidenceSpans,
                            double confidence, String confidenceSource, String reason) {
    }

    private final Lexicon lexicon;

    public FaultCardExtractor(Lexicon lexicon) {
        this.lexicon = lexicon;
    }

    public FaultCard extract(String rawText, String assetHint) {
        String haystack = (assetHint == null ? "" : assetHint + " " + rawText);

        List<Lexicon.Symptom> symptoms = lexicon.matchSymptoms(rawText);
        List<Lexicon.Component> components = lexicon.matchComponents(rawText);
        List<Lexicon.DeviceCategory> devices = lexicon.matchDevices(haystack);

        List<Evidence> evidence = new ArrayList<>();
        Lexicon.Symptom symptom = symptoms.isEmpty() ? null : symptoms.get(0);
        if (symptom != null) {
            evidence.addAll(spans(rawText, symptom.term(), "symptom"));
        }
        List<ComponentCandidate> candidates = new ArrayList<>();
        for (Lexicon.Component c : components) {
            candidates.add(new ComponentCandidate(c.code(), c.name(), "词表命中", c.term()));
            evidence.addAll(spans(rawText, c.term(), "component"));
        }
        List<DeviceCandidate> deviceCandidates = new ArrayList<>();
        for (Lexicon.DeviceCategory d : devices) {
            String alias = d.aliases().stream().filter(a -> haystack.contains(a)).findFirst().orElse(d.name());
            deviceCandidates.add(new DeviceCandidate(d.code(), d.name(), d.tier(), alias));
            // 证据跨度只对报修原话成立：资产指代里的命中只作候选，不伪造原文证据。
            evidence.addAll(spans(rawText, alias, "device"));
        }

        // 规则派生置信度：词表命中越多越高；不是模型输出，来源在产物里写明
        double confidence = 0.40;
        if (!deviceCandidates.isEmpty()) {
            confidence += 0.20;
        }
        if (symptom != null) {
            confidence += 0.20;
        }
        if (!candidates.isEmpty()) {
            confidence += 0.15;
        }
        confidence = Math.min(confidence, 0.99);

        String tier = deviceCandidates.isEmpty() ? "unknown" : deviceCandidates.get(0).tier();
        String reason;
        if (deviceCandidates.isEmpty()) {
            reason = "未从原话识别出设备类别，须医工指定资产";
        } else if (deviceCandidates.size() > 1) {
            reason = "识别出多个设备类别（歧义），须医工选定后再派单";
        } else if (symptom == null) {
            reason = "识别出设备类别但未命中现象词表，须人工补充故障现象";
        } else {
            reason = "命中设备类别、故障现象与部件词表，可生成故障卡（仍须医工确认）";
        }

        return new FaultCard(
                symptom == null ? null : symptom.code(),
                symptom == null ? null : symptom.text(),
                candidates, deviceCandidates, tier, evidence,
                round2(confidence), "规则派生（词表命中计数，非模型输出）", reason);
    }

    private List<Evidence> spans(String text, String term, String kind) {
        List<Evidence> out = new ArrayList<>();
        if (term == null || term.isBlank() || text == null) {
            return out;
        }
        int idx = text.indexOf(term);
        if (idx < 0) {
            return out;
        }
        out.add(new Evidence(idx, idx + term.length(), term, kind));
        return out;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
