package org.chaosforge.repair.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.function.Consumer;

/** 首屏四个关键数值；数值随刷新变化，点击钻取到对应视图。 */
public final class DashboardPanel extends JPanel {

    private final JButton[] cards = new JButton[4];
    private final JLabel updated = new JLabel();

    public DashboardPanel(Consumer<Integer> onDrill) {
        super(new BorderLayout(Tokens.SPACE_6, Tokens.SPACE_6));
        setBackground(Tokens.BG);
        setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_6, Tokens.SPACE_6,
                Tokens.SPACE_6, Tokens.SPACE_6));

        JLabel title = new JLabel("值班总览", JLabel.LEFT);
        title.setFont(Tokens.FONT_XL);
        title.setForeground(Tokens.TEXT);
        add(title, BorderLayout.NORTH);

        JPanel grid = new JPanel(new GridLayout(1, 4, Tokens.SPACE_4, Tokens.SPACE_4));
        grid.setOpaque(false);
        for (int i = 0; i < cards.length; i++) {
            JButton card = new JButton();
            card.setBackground(Tokens.PANEL);
            card.setForeground(Tokens.TEXT);
            card.setFont(Tokens.FONT_BASE);
            card.setBorder(BorderFactory.createLineBorder(Tokens.BORDER, 1, true));
            card.setFocusable(true);
            int index = i;
            card.addActionListener(e -> onDrill.accept(index));
            cards[i] = card;
            grid.add(card);
        }
        add(grid, BorderLayout.CENTER);

        updated.setFont(Tokens.FONT_XS);
        updated.setForeground(Tokens.TEXT_MUTED);
        add(updated, BorderLayout.SOUTH);
    }

    public void update(Iterable<DesktopModel.CountCard> values) {
        int i = 0;
        for (DesktopModel.CountCard c : values) {
            Color accent = i == 1 ? Tokens.DANGER : i == 3 ? Tokens.WARNING : Tokens.ACCENT;
            cards[i].setForeground(accent);
            cards[i].setText("<html><body style='width:150px;text-align:left'>"
                    + "<div style='color:" + Tokens.hex(Tokens.TEXT_SECOND) + ";font-size:12px'>" + c.title() + "</div>"
                    + "<div style='font-size:32px;font-weight:500'>" + c.value() + "</div>"
                    + "<div style='color:" + Tokens.hex(Tokens.TEXT_MUTED) + ";font-size:12px'>" + c.hint() + "</div>"
                    + "</body></html>");
            cards[i].setToolTipText("点击查看：" + c.title());
            i++;
        }
        updated.setText("数据来自本地工作态库；台账为权威源，回写状态以台账回执为准。");
    }
}
