package org.chaosforge.repair.ui;

import org.chaosforge.repair.domain.State;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

/** 基础组件工厂：按钮四态、徽标、状态标签、表格（排序/空态/斑马纹）、Toast 容器。 */
public final class UiComponents {

    private UiComponents() {
    }

    public static LoadingButton button(String text, boolean primary) {
        return new LoadingButton(text, primary);
    }

    /** 按钮：默认 / 悬停 / 按下 / 焦点可见 / 禁用 / 加载（loading 时文字变更并禁用）。 */
    public static final class LoadingButton extends JButton {
        private final boolean primary;
        private final String baseText;
        private boolean loading;

        public LoadingButton(String text, boolean primary) {
            super(text);
            this.baseText = text;
            this.primary = primary;
            setFocusable(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(primary ? 120 : 96, Tokens.ROW_STANDARD));
            setFont(Tokens.FONT_BASE);
            paintState(false, false);
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { if (isEnabled()) paintState(true, false); }
                @Override public void mouseExited(MouseEvent e) { paintState(false, false); }
                @Override public void mousePressed(MouseEvent e) { if (isEnabled()) paintState(true, true); }
                @Override public void mouseReleased(MouseEvent e) { if (isEnabled()) paintState(true, false); }
            });
            addFocusListener(new FocusListener() {
                @Override public void focusGained(FocusEvent e) { setBorder(BorderFactory.createLineBorder(Tokens.RING, 2)); }
                @Override public void focusLost(FocusEvent e) { paintState(false, false); }
            });
        }

        private void paintState(boolean hover, boolean pressed) {
            Color bg = !isEnabled() ? Tokens.PANEL_ALT
                    : primary ? (pressed ? Tokens.ACCENT_PRESS : hover ? Tokens.ACCENT_HOVER : Tokens.ACCENT)
                    : (pressed ? Tokens.BORDER : hover ? Tokens.PANEL_ALT : Tokens.PANEL);
            Color fg = !isEnabled() ? Tokens.TEXT_MUTED
                    : (primary || hover || pressed) ? Tokens.TEXT : Tokens.TEXT_SECOND;
            setBackground(bg);
            setForeground(fg);
            setBorder(BorderFactory.createLineBorder(primary ? bg : Tokens.BORDER, 1, true));
            setOpaque(true);
        }

        public void setLoading(boolean value) {
            loading = value;
            setEnabled(!value);
            setText(value ? "处理中…" : baseText);
            paintState(false, false);
        }

        public boolean isLoading() {
            return loading;
        }

        @Override public void setEnabled(boolean value) {
            super.setEnabled(value);
            paintState(false, false);
        }
    }

    public static JLabel priorityBadge(String priority) {
        Color c = Tokens.priority(priority);
        JLabel label = new JLabel(priority == null ? "—" : priority.toUpperCase(), SwingConstants.CENTER);
        label.setFont(Tokens.FONT_XS);
        label.setForeground(c);
        label.setBorder(BorderFactory.createLineBorder(c, 1, true));
        label.setOpaque(true);
        label.setBackground(Tokens.PANEL);
        label.setPreferredSize(new Dimension(Tokens.SPACE_8 * 2, Tokens.ROW_COMPACT - Tokens.SPACE_2));
        return label;
    }

    public static JLabel stateLabel(State state) {
        JLabel label = new JLabel(UiText.stateName(state));
        label.setFont(Tokens.FONT_SM);
        label.setForeground(state == State.CLOSED ? Tokens.SUCCESS
                : state == State.PENDING_VERIFICATION ? Tokens.WARNING : Tokens.TEXT_SECOND);
        return label;
    }

    public static JTable table(String[] columns, List<Object[]> rows) {
        DefaultTableModel model = new DefaultTableModel(rows.toArray(Object[][]::new), columns) {
            @Override public Class<?> getColumnClass(int column) {
                return String.class;
            }
        };
        JTable table = new JTable(model);
        table.setRowHeight(Tokens.ROW_STANDARD);
        table.setFont(Tokens.FONT_SM);
        table.setBackground(Tokens.PANEL);
        table.setForeground(Tokens.TEXT);
        table.setGridColor(Tokens.BORDER);
        table.setSelectionBackground(Tokens.PANEL_ALT);
        table.setSelectionForeground(Tokens.TEXT);
        table.setRowSorter(new TableRowSorter<>(model));
        table.getTableHeader().setFont(Tokens.FONT_XS);
        table.getTableHeader().setBackground(Tokens.PANEL_ALT);
        table.getTableHeader().setForeground(Tokens.TEXT_SECOND);
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                                     boolean focus, int row, int column) {
                super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                setBackground(selected ? Tokens.PANEL_ALT : row % 2 == 0 ? Tokens.PANEL : Tokens.PANEL_ALT);
                setForeground(Tokens.TEXT);
                setFont(column == 0 ? Tokens.FONT_MONO : Tokens.FONT_SM);
                setBorder(BorderFactory.createEmptyBorder(0, Tokens.SPACE_2, 0, Tokens.SPACE_2));
                return this;
            }
        });
        return table;
    }

    /** 同一时刻最多一个 toast，同类消息合并，4 秒自动消失。 */
    public static final class ToastHost extends JPanel {
        private final JLabel label = new JLabel();
        private long expiresAt;

        public ToastHost() {
            super(new BorderLayout());
            setOpaque(false);
            label.setFont(Tokens.FONT_SM);
            label.setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_1, Tokens.SPACE_3,
                    Tokens.SPACE_1, Tokens.SPACE_3));
            add(label, BorderLayout.CENTER);
            setVisible(false);
        }

        public void show(String message, Kind kind) {
            if (isVisible() && message.equals(label.getText())) {
                expiresAt = System.currentTimeMillis() + Tokens.TOAST_MS;
                return;
            }
            label.setText(message);
            setBackground(kind.color);
            setOpaque(true);
            expiresAt = System.currentTimeMillis() + Tokens.TOAST_MS;
            setVisible(true);
            new Thread(() -> {
                try {
                    Thread.sleep(Math.max(0, expiresAt - System.currentTimeMillis()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                javax.swing.SwingUtilities.invokeLater(() -> {
                    if (System.currentTimeMillis() >= expiresAt) {
                        setVisible(false);
                    }
                });
            }, "erd-toast").start();
        }
    }

    /** 面板向主窗口发Toast的统一入口，避免各面板自建提示组件。 */
    public interface ToastSink {
        void toast(String message, Kind kind);
    }

    public enum Kind {
        SUCCESS(Tokens.SUCCESS), WARNING(Tokens.WARNING), ERROR(Tokens.DANGER), INFO(Tokens.INFO);

        public final Color color;

        Kind(Color color) {
            this.color = color;
        }
    }

    public static JPanel flow(int gap, Component... children) {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, gap, Tokens.SPACE_2));
        panel.setOpaque(false);
        for (Component c : children) {
            panel.add(c);
        }
        return panel;
    }
}
