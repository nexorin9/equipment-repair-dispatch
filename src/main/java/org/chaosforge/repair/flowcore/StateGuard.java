package org.chaosforge.repair.flowcore;

import org.chaosforge.repair.domain.State;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 7 态合法迁移表集中单点。非法转换一律拒绝，状态保持原值；调用方创建 incident。
 *
 * <p>「待派单」是实例启动前工作态，实例一经启动即为 DISPATCHED；
 * 「待接单」是 DISPATCHED 的展示名，不拆成第二个落库枚举。
 */
public final class StateGuard {

    private static final Map<State, Set<State>> ALLOWED = new EnumMap<>(State.class);

    static {
        ALLOWED.put(State.DISPATCHED, set(State.ACCEPTED, State.AWAITING_PARTS, State.OUTSOURCED));
        ALLOWED.put(State.ACCEPTED, set(State.IN_PROGRESS));
        ALLOWED.put(State.IN_PROGRESS, set(State.AWAITING_PARTS, State.OUTSOURCED, State.PENDING_VERIFICATION));
        ALLOWED.put(State.AWAITING_PARTS, set(State.IN_PROGRESS, State.OUTSOURCED));
        ALLOWED.put(State.OUTSOURCED, set(State.IN_PROGRESS, State.AWAITING_PARTS));
        ALLOWED.put(State.PENDING_VERIFICATION, set(State.CLOSED, State.IN_PROGRESS));
        ALLOWED.put(State.CLOSED, Set.of());
    }

    private static Set<State> set(State... states) {
        return new LinkedHashSet<>(java.util.Arrays.asList(states));
    }

    public static boolean canTransition(State from, State to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static Set<State> allowedFrom(State from) {
        return Set.copyOf(ALLOWED.getOrDefault(from, Set.of()));
    }

    /** 校验并给出可读拒绝原因；不修改任何状态。 */
    public static void transition(State from, State to, String context) {
        if (!canTransition(from, to)) {
            throw new IllegalTransitionException("非法状态转换（" + (context == null ? "无上下文" : context)
                    + "）：当前态 " + from.apiValue() + " → 目标态 " + to.apiValue()
                    + "；允许目标集 " + allowedFrom(from));
        }
    }

    /** 回写 closed 的唯一合法路径。 */
    public static boolean isSignoffPath(State from, State to) {
        return from == State.PENDING_VERIFICATION && to == State.CLOSED;
    }

    public static final class IllegalTransitionException extends RuntimeException {
        public IllegalTransitionException(String message) {
            super(message);
        }
    }
}
