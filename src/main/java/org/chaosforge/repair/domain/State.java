package org.chaosforge.repair.domain;

/**
 * 工单 7 态（与资产台账写入字段一一对应）。
 *
 * <p>「待派单」是实例启动前的工作态，不落 state 枚举；实例一经启动即为 DISPATCHED。
 * 「待接单」是 DISPATCHED 节点的中文展示名，避免把同一业务态拆成两个落库值。
 */
public enum State {
    DISPATCHED("dispatched", "已派单 / 待接单"),
    ACCEPTED("accepted", "已接单"),
    IN_PROGRESS("in_progress", "处理中"),
    AWAITING_PARTS("awaiting_parts", "待配件"),
    OUTSOURCED("outsourced", "外委中"),
    PENDING_VERIFICATION("pending_verification", "待验收"),
    CLOSED("closed", "已关闭");

    private final String apiValue;
    private final String cn;

    State(String apiValue, String cn) {
        this.apiValue = apiValue;
        this.cn = cn;
    }

    public String apiValue() {
        return apiValue;
    }

    public String cn() {
        return cn;
    }

    public static State fromApi(String value) {
        for (State s : values()) {
            if (s.apiValue.equalsIgnoreCase(value) || s.name().equalsIgnoreCase(value)) {
                return s;
            }
        }
        throw new IllegalArgumentException("未知工单状态：" + value);
    }
}
