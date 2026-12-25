package org.chaosforge.repair.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.FlowLayout;

/**
 * 统一三态容器：加载（骨架 + 文案）、空态（为什么空 + 下一步）、错误态（错误码 + 原因 + 重试）。
 * 每个数据面板都通过它切换内容，避免裸空白页冒充正常态。
 */
public final class TriStatePanel extends JPanel {

    public record Error(String code, String reason) {
    }

    private final CardLayout cards = new CardLayout();
    private final JPanel holder = new JPanel(cards);
    private final JLabel loadingText = new JLabel("正在读台账…", SwingConstants.CENTER);
    private final JLabel emptyText = new JLabel("今日无逾期工单", SwingConstants.CENTER);
    private final JLabel errorText = new JLabel("", SwingConstants.CENTER);
    private final JButton retry = UiComponents.button("重试", false);
    private Component content;

    public TriStatePanel(String emptyHint) {
        super(new BorderLayout());
        emptyText.setText(emptyHint);
        loadingText.setFont(Tokens.FONT_BASE);
        loadingText.setForeground(Tokens.TEXT_SECOND);
        emptyText.setFont(Tokens.FONT_BASE);
        emptyText.setForeground(Tokens.TEXT_SECOND);
        errorText.setFont(Tokens.FONT_SM);
        errorText.setForeground(Tokens.DANGER);

        JPanel loading = centered(loadingText);
        JPanel empty = centered(emptyText);
        JPanel error = new JPanel(new BorderLayout());
        error.setBackground(Tokens.PANEL);
        error.add(errorText, BorderLayout.CENTER);
        JPanel retryRow = new JPanel(new FlowLayout(FlowLayout.CENTER));
        retryRow.setOpaque(false);
        retryRow.add(retry);
        error.add(retryRow, BorderLayout.SOUTH);

        holder.add(loading, "loading");
        holder.add(empty, "empty");
        holder.add(error, "error");
        add(holder, BorderLayout.CENTER);
        cards.show(holder, "empty");
    }

    private static JPanel centered(JLabel label) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(Tokens.PANEL);
        panel.setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_8, Tokens.SPACE_4,
                Tokens.SPACE_8, Tokens.SPACE_4));
        panel.add(label, BorderLayout.CENTER);
        return panel;
    }

    public void onRetry(Runnable action) {
        retry.addActionListener(e -> action.run());
    }

    public void showLoading(String message) {
        loadingText.setText(message == null ? "正在读台账…" : message);
        cards.show(holder, "loading");
    }

    public void showEmpty(String reasonAndNext) {
        emptyText.setText(reasonAndNext);
        cards.show(holder, "empty");
    }

    public void showError(Error error) {
        errorText.setText("<html><body style='color:" + Tokens.hex(Tokens.DANGER) + "'>错误码 " + error.code()
                + "：" + error.reason() + "</body></html>");
        cards.show(holder, "error");
    }

    public void showContent(Component component) {
        if (content != component) {
            if (content != null) {
                holder.remove(content);
            }
            content = component;
            holder.add(component, "content");
        }
        cards.show(holder, "content");
    }
}
