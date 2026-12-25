package org.chaosforge.repair.rules;

import org.chaosforge.repair.config.RuleBook;

import java.util.Map;

/**
 * 优先级判定：设备层级 × 故障严重度 → p1..p4，并给出命中规则与依据（文号 + 条款 + 原文）。
 */
public final class PriorityJudge {

    /** 判定结果。 */
    public record Decision(String priority, String ruleId, String ruleLabel, Long slaMinutes, String slaSource,
                           String basisDocNo, String basisClauseRef, String basisQuote, String basisSourceFile,
                           String reason) {
    }

    private final RuleBook rules;

    public PriorityJudge(RuleBook rules) {
        this.rules = rules;
    }

    /**
     * @param tier         设备层级（critical / monitoring / diagnostic / general / auxiliary）
     * @param symptomCode  命中的现象码；未命中为空
     */
    public Decision decide(String tier, String symptomCode) {
        for (RuleBook.PriorityRule r : rules.priorityRules()) {
            if (!r.tiers().contains(tier)) {
                continue;
            }
            boolean symptomOk = r.symptoms().contains("*")
                    || (symptomCode != null && r.symptoms().contains(symptomCode));
            if (!symptomOk) {
                continue;
            }
            Map<String, Object> basis = r.basis();
            String reason = "设备层级 " + tier
                    + (symptomCode == null ? "" : "，现象 " + symptomCode)
                    + " → 命中 " + r.id() + "（" + r.label() + "）";
            return new Decision(r.priority(), r.id(), r.label(), r.slaMinutes(), r.slaSource(),
                    str(basis.get("doc_no")), str(basis.get("clause_ref")), str(basis.get("quote")),
                    str(basis.get("source_file")), reason);
        }
        // 没有规则命中：退到最低优先级，仍给出依据（查对制度·1）
        RuleBook.PriorityRule last = rules.priorityRules().get(rules.priorityRules().size() - 1);
        Map<String, Object> basis = last.basis();
        return new Decision(last.priority(), last.id(), last.label(), last.slaMinutes(), last.slaSource(),
                str(basis.get("doc_no")), str(basis.get("clause_ref")), str(basis.get("quote")),
                str(basis.get("source_file")), "设备层级未识别，退到最低优先级 " + last.priority());
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
