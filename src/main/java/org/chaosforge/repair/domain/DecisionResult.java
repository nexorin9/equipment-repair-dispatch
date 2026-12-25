package org.chaosforge.repair.domain;

import java.util.List;

/** 决策结果：结论 + 命中链 + 未命中原因，供窗口展开与事后回放。 */
public record DecisionResult(
        String decisionKey,
        Status status,
        Object conclusion,
        String ruleId,
        String label,
        List<RuleTrace> chain,
        String reason) {

    public enum Status { MATCHED, NO_CONCLUSION, UNKNOWN, TYPE_ERROR }

    public record RuleTrace(String ruleId, boolean matched, String detail, String variables) {
    }

    public boolean matched() {
        return status == Status.MATCHED;
    }
}
