package org.chaosforge.repair.rules;

/**
 * 一条条款的判定结果。
 *
 * @param duty                 义务类型：none / record / check / signoff / ensure_available /
 *                             allocate / report / approve / unspecified
 * @param dutyRuleId           命中的义务规则号（D01…D07）；none / unspecified 时为空
 * @param scope                适用范畴：none / equipment / hospital / records / clinical /
 *                             insurance / pharmacy
 * @param scopeRuleId          命中的范畴规则
 * @param appliesToRepairOrder 是否落到设备维保工单：yes / manual / no
 * @param deadlineMinutes      条款自带的时限（分钟）；无则 null
 * @param deadlineRuleId       时限规则号
 * @param signoffRequired      是否要求签字确认
 * @param reason               判定理由（中文一句话，出现在产物里）
 */
public record Verdict(String duty, String dutyRuleId, String scope, String scopeRuleId,
                      String appliesToRepairOrder, Long deadlineMinutes, String deadlineRuleId,
                      boolean signoffRequired, String reason) {

    public boolean hasDuty() {
        return !"none".equals(duty);
    }

    public boolean isPositive() {
        return "yes".equals(appliesToRepairOrder) || "manual".equals(appliesToRepairOrder);
    }
}
