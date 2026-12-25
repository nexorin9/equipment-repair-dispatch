package org.chaosforge.repair.ui;

import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Font;

/**
 * 设计令牌唯一来源。组件不得出现裸色值、裸字号、裸间距。
 *
 * <p>深色中性底 + 单一强调色，语义色只用于状态，不用于装饰；深色模式是独立令牌，
 * 不是浅色反相。中文系统字体栈由 JDK 按平台回退，不联网加载字体。
 */
public final class Tokens {

    private Tokens() {
    }

    // ---- 中性色（深色主题）----
    public static final Color BG = color("#0F1419");
    public static final Color PANEL = color("#171E26");
    public static final Color PANEL_ALT = color("#1E2731");
    public static final Color BORDER = color("#2B3643");
    public static final Color TEXT = color("#E6EDF3");
    public static final Color TEXT_SECOND = color("#9BA8B5");
    public static final Color TEXT_MUTED = color("#6E7D8B");

    // ---- 强调色与语义色 ----
    public static final Color ACCENT = color("#2F7FE8");
    public static final Color ACCENT_HOVER = color("#4A94F0");
    public static final Color ACCENT_PRESS = color("#2569C4");
    public static final Color RING = color("#7FB4F5");
    public static final Color DANGER = color("#F2555A");
    public static final Color WARNING = color("#F0A35E");
    public static final Color SUCCESS = color("#35C08E");
    public static final Color INFO = color("#55B7F0");

    // ---- 优先级徽标（p1 最急，p4 最缓）----
    public static final Color P1 = DANGER;
    public static final Color P2 = WARNING;
    public static final Color P3 = INFO;
    public static final Color P4 = TEXT_MUTED;

    // ---- 8px 栅格 ----
    public static final int SPACE_1 = 4;
    public static final int SPACE_2 = 8;
    public static final int SPACE_3 = 12;
    public static final int SPACE_4 = 16;
    public static final int SPACE_6 = 24;
    public static final int SPACE_8 = 32;
    public static final int RADIUS = 6;
    public static final int ROW_STANDARD = 36;
    public static final int ROW_COMPACT = 32;
    public static final int ROW_CLICKABLE = 44;

    // ---- 字体层级：Windows 落到微软雅黑，Mac 回退苹方 ----
    public static final Font FONT_2XS = font(11);
    public static final Font FONT_XS = font(12);
    public static final Font FONT_SM = font(13);
    public static final Font FONT_BASE = font(14);
    public static final Font FONT_LG = font(16);
    public static final Font FONT_XL = font(20);
    public static final Font FONT_KPI = font(32);
    public static final Font FONT_MONO = new Font("Consolas", Font.PLAIN, 13);

    // ---- 动效时长 ----
    public static final int DUR_1 = 120;
    public static final int DUR_2 = 180;
    public static final int DUR_3 = 240;
    public static final int TOAST_MS = 4000;

    public static Color color(String hex) {
        // hasAlpha=true 时 int 按 ARGB 解释，必须显式补齐 FF，否则颜色几乎全透明。
        return new Color(0xFF000000 | Integer.parseInt(hex.substring(1), 16), true);
    }

    /** 供 HTML 片段使用，避免组件里出现裸色值。 */
    public static String hex(Color color) {
        return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
    }

    private static Font font(int size) {
        return new Font("Microsoft YaHei", Font.PLAIN, size);
    }

    /** 统一 Swing 默认控件外观，禁止裸默认样式；所有取值仍来自令牌。 */
    public static void installSwingDefaults() {
        UIManager.put("Panel.background", PANEL);
        UIManager.put("Panel.foreground", TEXT);
        UIManager.put("Label.foreground", TEXT);
        UIManager.put("TextArea.background", PANEL);
        UIManager.put("TextArea.foreground", TEXT);
        UIManager.put("TextPane.background", PANEL);
        UIManager.put("TextPane.foreground", TEXT);
        UIManager.put("TextField.background", PANEL);
        UIManager.put("TextField.foreground", TEXT);
        UIManager.put("List.background", PANEL);
        UIManager.put("List.foreground", TEXT);
        UIManager.put("List.selectionBackground", ACCENT);
        UIManager.put("List.selectionForeground", TEXT);
        UIManager.put("ComboBox.background", PANEL);
        UIManager.put("ComboBox.foreground", TEXT);
        UIManager.put("ComboBox.selectionBackground", ACCENT);
        UIManager.put("ComboBox.selectionForeground", TEXT);
        UIManager.put("Button.background", PANEL);
        UIManager.put("Button.foreground", TEXT);
        UIManager.put("Table.background", PANEL);
        UIManager.put("Table.foreground", TEXT);
        UIManager.put("TableHeader.background", PANEL_ALT);
        UIManager.put("TableHeader.foreground", TEXT_SECOND);
        UIManager.put("Tree.background", PANEL);
        UIManager.put("Tree.foreground", TEXT);
        UIManager.put("ScrollPane.background", PANEL);
        UIManager.put("Viewport.background", PANEL);
        UIManager.put("MenuBar.background", PANEL);
        UIManager.put("MenuBar.foreground", TEXT);
        UIManager.put("Menu.background", PANEL);
        UIManager.put("Menu.foreground", TEXT);
        UIManager.put("MenuItem.background", PANEL);
        UIManager.put("MenuItem.foreground", TEXT);
        UIManager.put("ToolTip.background", PANEL_ALT);
        UIManager.put("ToolTip.foreground", TEXT);
        UIManager.put("OptionPane.background", PANEL);
        UIManager.put("OptionPane.messageForeground", TEXT);
    }

    public static Color priority(String level) {
        return switch (level == null ? "" : level.toLowerCase()) {
            case "p1" -> P1;
            case "p2" -> P2;
            case "p3" -> P3;
            default -> P4;
        };
    }
}
