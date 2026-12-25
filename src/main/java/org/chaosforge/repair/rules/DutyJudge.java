package org.chaosforge.repair.rules;

import org.chaosforge.repair.config.RuleBook;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规范义务判定内核：一条条款 → 义务类型 + 适用范畴 + 是否落到设备维保工单 + 时限 + 签字要求。
 *
 * <p>判定全部由 config/rules.yaml 驱动（见 {@link RuleBook}），本类只负责执行顺序：
 * 规范句式 → 义务类型 → 适用范畴 → 时限 → 签字。判定依据（文号 + 条款号）由调用方带上。
 */
public final class DutyJudge {

    private final RuleBook rules;

    public DutyJudge(RuleBook rules) {
        this.rules = rules;
    }

    /** 判定一条条款；{@code docNo} 与 {@code clauseRef} 只用于回链，不影响判定结果。 */
    public Verdict judge(String text, String docNo, String clauseRef, String sourceFile) {
        boolean hasModal = hasModal(text);

        String duty = "none";
        String dutyRuleId = "";
        if (hasModal) {
            duty = "unspecified";
            for (RuleBook.PatternRule r : rules.dutyRules()) {
                if (r.matches(text)) {
                    duty = r.value();
                    dutyRuleId = r.id();
                    break;
                }
            }
        }

        String scope = "none";
        String scopeRuleId = "";
        if (hasModal) {
            // 适用范畴分两层判定：先看 strong（决定归属的子系统名词），
            // strong 全不命中时才看 weak（院内通用词）；同层内取最早出现的词。
            for (String tier : new String[]{"strong", "weak"}) {
                int best = Integer.MAX_VALUE;
                for (RuleBook.PatternRule r : rules.scopeRules()) {
                    if (!tier.equals(r.tier())) {
                        continue;
                    }
                    int at = firstMatch(text, r);
                    if (at >= 0 && at < best) {
                        best = at;
                        scope = r.value();
                        scopeRuleId = r.id();
                    }
                }
                if (best != Integer.MAX_VALUE) {
                    break;
                }
            }
            if (scope.equals("none")) {
                scope = "clinical"; // 无子系统词 → 归临床诊疗范畴
            }
        }
        String applies = rules.appliesFor(scope);

        Long deadline = null;
        String deadlineRuleId = "";
        for (RuleBook.DeadlineRule r : rules.deadlineRules()) {
            Matcher m = r.pattern().matcher(text);
            if (m.find()) {
                long minutes = Long.parseLong(m.group(1)) * r.multiplier();
                if (deadline == null || minutes < deadline) {
                    deadline = minutes;
                    deadlineRuleId = r.id();
                }
            }
        }

        boolean signoff = false;
        for (Pattern p : rules.signoffPatterns()) {
            if (p.matcher(text).find()) {
                signoff = true;
                break;
            }
        }

        String reason = buildReason(duty, dutyRuleId, scope, scopeRuleId, applies, deadline, deadlineRuleId, signoff);
        return new Verdict(duty, dutyRuleId, scope, scopeRuleId, applies, deadline, deadlineRuleId, signoff, reason);
    }

    private boolean hasModal(String text) {
        for (Pattern p : rules.modalPatterns()) {
            if (p.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    /** 规则里最早命中位置；没有命中返回 -1。 */
    private int firstMatch(String text, RuleBook.PatternRule rule) {
        int best = -1;
        for (Pattern p : rule.patterns()) {
            Matcher m = p.matcher(text);
            if (m.find() && (best < 0 || m.start() < best)) {
                best = m.start();
            }
        }
        return best;
    }

    private String buildReason(String duty, String dutyRuleId, String scope, String scopeRuleId,
                               String applies, Long deadline, String deadlineRuleId, boolean signoff) {
        if ("none".equals(duty)) {
            return "无规范句式，判不出可执行义务";
        }
        if ("unspecified".equals(duty)) {
            return "有规范句式但义务类型未归类，需人工判断";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("命中 ").append(dutyRuleId).append(' ').append(scopeOf(scope));
        if (!deadlineRuleId.isEmpty()) {
            sb.append("，时限 ").append(deadline).append(" 分钟");
        }
        if (signoff) {
            sb.append("，要求签字确认");
        }
        sb.append("；对设备维保工单：").append(appliesLabel(applies));
        return sb.toString();
    }

    private String scopeOf(String scope) {
        return switch (scope) {
            case "equipment" -> "设备设施与后勤";
            case "hospital" -> "院内运行";
            case "records" -> "病历病案与文书";
            case "clinical" -> "临床诊疗";
            case "insurance" -> "医保基金与支付";
            case "pharmacy" -> "药品与处方";
            default -> "无适用范畴";
        };
    }

    private String appliesLabel(String applies) {
        return switch (applies) {
            case "yes" -> "直接承接";
            case "manual" -> "需人工确认";
            default -> "不承接";
        };
    }
}
