package org.chaosforge.repair.ui;

import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.List;

/** 五类待办与验收签字：签字前处置结论只是草稿，二次确认后才回写台账。 */
public final class TodoPanel extends JPanel {

    private final DesktopModel model;
    private final UiComponents.ToastSink toast;
    private final DefaultTableModel tableModel = new DefaultTableModel(
            new String[]{"工单号", "资产", "科室", "优先级", "当前状态", "等待人", "回写"}, 0);
    private final javax.swing.JTable table = UiComponents.table(
            new String[]{"工单号", "资产", "科室", "优先级", "当前状态", "等待人", "回写"}, List.of());
    private final JScrollPane tableScroll = new JScrollPane(table);
    private final JTextArea disposal = new JTextArea(5, 30);
    private final JTextField actor = new JTextField("科室丙", 10);
    private final JTextArea pending = new JTextArea(5, 30);
    private final TriStatePanel statePanel = new TriStatePanel("当前无待办；节点流转后会自动出现在这里。");
    private String selectedRepairNo;

    public TodoPanel(DesktopModel model, UiComponents.ToastSink toast) {
        super(new BorderLayout(Tokens.SPACE_4, Tokens.SPACE_4));
        this.model = model;
        this.toast = toast;
        setBackground(Tokens.BG);
        setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_4, Tokens.SPACE_4,
                Tokens.SPACE_4, Tokens.SPACE_4));

        JLabel title = new JLabel("五类待办 · 验收签字", JLabel.LEFT);
        title.setFont(Tokens.FONT_LG);
        title.setForeground(Tokens.TEXT);
        add(title, BorderLayout.NORTH);

        JPanel actions = new JPanel(new GridLayout(2, 3, Tokens.SPACE_2, Tokens.SPACE_2));
        actions.setOpaque(false);
        actions.add(action("派单（选工程师）", this::doAssign));
        actions.add(action("接单", () -> doTransition(State.ACCEPTED, "工程师接单")));
        actions.add(action("到场登记", () -> doTransition(State.IN_PROGRESS, "工程师到场")));
        actions.add(action("配件到位登记", () -> doTransition(State.AWAITING_PARTS, "登记配件等待")));
        actions.add(action("处置完成，提交验收", () -> doTransition(State.PENDING_VERIFICATION, "处置完成")));
        actions.add(action("验收签字（唯一回写触发点）", this::doSignoff));

        JPanel right = new JPanel(new BorderLayout(Tokens.SPACE_2, Tokens.SPACE_2));
        right.setBackground(Tokens.PANEL);
        right.add(labeled("处置结论（签字前只存本地草稿）", new JScrollPane(disposal)), BorderLayout.CENTER);
        JPanel actorRow = new JPanel(new FlowLayout(FlowLayout.LEFT));
        actorRow.setOpaque(false);
        actorRow.add(new JLabel("签字人"));
        actorRow.add(actor);
        right.add(actorRow, BorderLayout.NORTH);
        right.add(labeled("待补写队列（可人工重投）", new JScrollPane(pending)), BorderLayout.SOUTH);

        JPanel left = new JPanel(new BorderLayout());
        left.setOpaque(false);
        left.add(tableScroll, BorderLayout.CENTER);
        left.add(actions, BorderLayout.SOUTH);
        statePanel.showContent(left);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, statePanel, right);
        split.setResizeWeight(0.58);
        add(split, BorderLayout.CENTER);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) {
                return;
            }
            int row = table.getSelectedRow();
            if (row >= 0) {
                selectedRepairNo = String.valueOf(tableModel.getValueAt(row, 0));
            }
        });
    }

    private JPanel labeled(String text, java.awt.Component child) {
        JPanel p = new JPanel(new BorderLayout(0, Tokens.SPACE_1));
        p.setOpaque(false);
        JLabel l = new JLabel(text);
        l.setFont(Tokens.FONT_XS);
        l.setForeground(Tokens.TEXT_SECOND);
        p.add(l, BorderLayout.NORTH);
        p.add(child, BorderLayout.CENTER);
        return p;
    }

    private JButton action(String text, Runnable runnable) {
        JButton button = UiComponents.button(text, false);
        button.addActionListener(e -> {
            if (selectedRepairNo == null) {
                toast.toast("请先选中一条待办", UiComponents.Kind.WARNING);
                return;
            }
            SwingUtilities.invokeLater(runnable);
        });
        return button;
    }

    public void refresh() {
        SwingUtilities.invokeLater(() -> {
            try {
                tableModel.setRowCount(0);
                for (RepairOrder order : model.orders()) {
                    if (order.state() == State.CLOSED) {
                        continue;
                    }
                    tableModel.addRow(new Object[]{order.repairNo(), UiText.asset(order.assetCode()), order.deptName(),
                            order.priority(), UiText.stateName(order.state()), order.assignedEngineer(),
                            order.syncState()});
                }
                table.setModel(tableModel);
                table.setRowSorter(new javax.swing.table.TableRowSorter<>(tableModel));
                StringBuilder sb = new StringBuilder();
                for (var item : model.pending()) {
                    sb.append(item.repairNo()).append("｜").append(item.failureReason())
                            .append("｜尝试 ").append(item.attempts()).append(" 次｜下次 ")
                            .append(UiText.chineseDate(item.nextRetryAt())).append('\n');
                }
                pending.setText(sb.length() == 0 ? "无待补写记录。" : sb.toString());
                pending.setEditable(false);
                statePanel.showContent(tableScroll);
            } catch (Exception e) {
                statePanel.showError(new TriStatePanel.Error("TODO_UNAVAILABLE", e.getMessage()));
            }
        });
    }

    private void doAssign() {
        String engineer = JOptionPane.showInputDialog(this, "派单给（当班工程师）", "工程师乙");
        if (engineer == null || engineer.isBlank()) {
            return;
        }
        try {
            model.assign(selectedRepairNo, engineer.trim());
            toast.toast("已派单给 " + engineer.trim(), UiComponents.Kind.SUCCESS);
            refresh();
        } catch (Exception e) {
            toast.toast("派单失败：" + e.getMessage(), UiComponents.Kind.ERROR);
        }
    }

    private void doTransition(State to, String detail) {
        try {
            model.transition(selectedRepairNo, to, "工程师乙", detail);
            toast.toast("已流转到 " + UiText.stateName(to), UiComponents.Kind.SUCCESS);
            refresh();
        } catch (Exception e) {
            toast.toast("流转被拒绝：" + e.getMessage(), UiComponents.Kind.ERROR);
        }
    }

    private void doSignoff() {
        RepairOrder order = model.db().orders.find(selectedRepairNo);
        if (order == null || order.state() != State.PENDING_VERIFICATION) {
            toast.toast("只有「待验收」单据可以签字回写", UiComponents.Kind.WARNING);
            return;
        }
        String message = "确认验收签字？将回写以下字段：\n"
                + "· state = closed\n· closed_at = " + java.time.LocalDateTime.now() + "\n"
                + "· disposal_note = " + UiText.truncate(disposal.getText(), 60) + "\n\n"
                + "签字前处置结论只是本地草稿。";
        int confirm = JOptionPane.showConfirmDialog(this, message, "验收签字二次确认",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.OK_OPTION) {
            return;
        }
        String result = model.signoff(selectedRepairNo, actor.getText().trim(), disposal.getText());
        toast.toast(result, result.startsWith("已回写") ? UiComponents.Kind.SUCCESS : UiComponents.Kind.WARNING);
        refresh();
    }
}
