package org.chaosforge.repair.ui;

import org.chaosforge.repair.domain.State;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** UI 工具类：等待时长、中文日期、状态中文名（与 7 态一一对应）。 */
public final class UiText {

    private UiText() {
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy年M月d日");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    public static String waitTime(long minutes) {
        if (minutes < 0) {
            return "未知";
        }
        if (minutes < 60) {
            return minutes + " 分钟";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return hours + " 小时 " + (minutes % 60) + " 分";
        }
        return hours / 24 + " 天 " + (hours % 24) + " 小时";
    }

    public static String chineseDate(String iso) {
        if (iso == null || iso.isBlank()) {
            return "—";
        }
        try {
            LocalDateTime time = LocalDateTime.parse(iso);
            return DATE.format(time) + " " + TIME.format(time);
        } catch (RuntimeException e) {
            return iso.length() > 16 ? iso.substring(0, 16) : iso;
        }
    }

    public static String stateName(State state) {
        if (state == null) {
            return "状态未知";
        }
        return switch (state) {
            case DISPATCHED -> "已派单 / 待接单";
            case ACCEPTED -> "已接单";
            case IN_PROGRESS -> "处理中";
            case AWAITING_PARTS -> "待配件";
            case OUTSOURCED -> "外委中";
            case PENDING_VERIFICATION -> "待验收";
            case CLOSED -> "已关闭";
        };
    }

    public static String asset(String code) {
        return code == null || code.isBlank() ? "资产未校验" : code;
    }

    public static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        String one = text.replace('\n', ' ').trim();
        return one.length() <= max ? one : one.substring(0, max) + "…";
    }
}
