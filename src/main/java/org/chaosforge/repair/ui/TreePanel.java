package org.chaosforge.repair.ui;

import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.flowcore.ActivityTree;
import org.chaosforge.repair.flowcore.IncidentService;
import org.chaosforge.repair.domain.State;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.time.LocalDateTime;
import java.util.List;

/** 在途工单树：直接呈现 flowcore 活动树，不重新发明状态；节点可展开 incident 与三处置。 */
public final class TreePanel extends JPanel {

    private final DesktopModel model;
    private final UiComponents.ToastSink toast;
    private final JTree tree = new JTree(new DefaultMutableTreeNode("加载中"));
    private final JTextField search = new JTextField(14);
    private final JComboBox<String> stateFilter = new JComboBox<>();
    private final JComboBox<String> deptFilter = new JComboBox<>();
    private final JComboBox<String> engineerFilter = new JComboBox<>();
    private final JTextArea detail = new JTextArea(8, 40);
    private final JTextArea opinion = new JTextArea(2, 20);
    private final TriStatePanel statePanel = new TriStatePanel("当前无在途工单；新派单后会自动出现在这里。");
    private final JLabel lastSuccess = new JLabel("上次成功读取：—");
    private String selectedRepairNo;
    private Incident selectedIncident;

    public TreePanel(DesktopModel model, UiComponents.ToastSink toast) {
        super(new BorderLayout(Tokens.SPACE_4, Tokens.SPACE_4));
        this.model = model;
        this.toast = toast;
        setBackground(Tokens.BG);
        setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_4, Tokens.SPACE_4,
                Tokens.SPACE_4, Tokens.SPACE_4));

        JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, Tokens.SPACE_2, Tokens.SPACE_2));
        filters.setOpaque(false);
        stateFilter.setModel(new DefaultComboBoxModel<>(new String[]{"全部状态", "已派单", "已接单", "处理中",
                "待配件", "外委中", "待验收", "已关闭"}));
        deptFilter.setModel(new DefaultComboBoxModel<>(new String[]{"全部科室"}));
        engineerFilter.setModel(new DefaultComboBoxModel<>(new String[]{"全部工程师"}));
        filters.add(search);
        filters.add(stateFilter);
        filters.add(deptFilter);
        filters.add(engineerFilter);
        JButton refresh = UiComponents.button("刷新", false);
        filters.add(refresh);
        add(filters, BorderLayout.NORTH);

        tree.setBackground(Tokens.PANEL);
        tree.setForeground(Tokens.TEXT);
        tree.setFont(Tokens.FONT_SM);
        tree.setCellRenderer(new NodeRenderer());
        tree.addTreeSelectionListener(e -> onSelect());
        JScrollPane treeScroll = new JScrollPane(tree);
        statePanel.showContent(treeScroll);

        detail.setEditable(false);
        detail.setFont(Tokens.FONT_SM);
        detail.setBackground(Tokens.PANEL);
        detail.setForeground(Tokens.TEXT);
        opinion.setFont(Tokens.FONT_SM);
        opinion.setBackground(Tokens.PANEL);
        opinion.setForeground(Tokens.TEXT);
        JPanel actions = new JPanel(new GridLayout(1, 3, Tokens.SPACE_2, Tokens.SPACE_2));
        actions.setOpaque(false);
        actions.add(disposition("重试", IncidentService.Disposition.RETRY));
        actions.add(disposition("标记已线下处理", IncidentService.Disposition.OFFLINE_HANDLED));
        actions.add(disposition("驳回", IncidentService.Disposition.REJECT));
        JPanel right = new JPanel(new BorderLayout(Tokens.SPACE_2, Tokens.SPACE_2));
        right.setBackground(Tokens.PANEL);
        right.add(new JScrollPane(detail), BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(new JScrollPane(opinion), BorderLayout.CENTER);
        bottom.add(actions, BorderLayout.SOUTH);
        right.add(bottom, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, statePanel, right);
        split.setResizeWeight(0.55);
        add(split, BorderLayout.CENTER);
        add(lastSuccess, BorderLayout.SOUTH);

        refresh.addActionListener(e -> refresh());
        search.addActionListener(e -> refresh());
        stateFilter.addActionListener(e -> refresh());
        deptFilter.addActionListener(e -> refresh());
        engineerFilter.addActionListener(e -> refresh());
        statePanel.onRetry(this::refresh);
    }

    private JButton disposition(String text, IncidentService.Disposition disposition) {
        JButton button = UiComponents.button(text, false);
        button.addActionListener(e -> {
            if (selectedIncident == null) {
                toast.toast("请先选中一个 incident", UiComponents.Kind.WARNING);
                return;
            }
            String result = model.disposeIncident(selectedIncident.incidentId(), disposition,
                    "医工甲", opinion.getText(), () -> model.appendEvent(selectedIncident.repairNo(),
                            selectedIncident.nodeKey(), "医工甲", "INCIDENT_RETRY", "人工重试"));
            toast.toast(result, result.startsWith("已处置") ? UiComponents.Kind.SUCCESS : UiComponents.Kind.ERROR);
            refresh();
        });
        return button;
    }

    public void refresh() {
        statePanel.showLoading("正在读在途工单树…");
        SwingUtilities.invokeLater(() -> {
            try {
                List<org.chaosforge.repair.domain.RepairOrder> orders = model.orders();
                String keyword = search.getText().trim();
                String stateText = String.valueOf(stateFilter.getSelectedItem());
                DefaultMutableTreeNode root = new DefaultMutableTreeNode("在途工单（" + orders.size() + "）");
                int shown = 0;
                for (var order : orders) {
                    if (!matches(order, keyword, stateText)) {
                        continue;
                    }
                    shown++;
                    DefaultMutableTreeNode orderNode = new DefaultMutableTreeNode(order);
                    List<ActivityTree.Node> nodes = model.tree(order.repairNo());
                    for (ActivityTree.Node node : nodes) {
                        orderNode.add(toNode(node));
                    }
                    root.add(orderNode);
                }
                tree.setModel(new DefaultTreeModel(root));
                for (int i = 0; i < tree.getRowCount(); i++) {
                    tree.expandRow(i);
                }
                lastSuccess.setText("上次成功读取：" + LocalDateTime.now() + "；筛选后 " + shown + " 单");
                if (shown == 0) {
                    statePanel.showEmpty("当前筛选条件下无工单；可清空搜索词或切换状态。");
                } else {
                    statePanel.showContent(new JScrollPane(tree));
                }
            } catch (Exception e) {
                statePanel.showError(new TriStatePanel.Error("TREE_UNAVAILABLE",
                        "树数据不可用：" + e.getMessage() + "；" + lastSuccess.getText()));
            }
        });
    }

    private static boolean matches(org.chaosforge.repair.domain.RepairOrder o, String keyword, String stateText) {
        if (!keyword.isBlank() && !(o.repairNo() + o.assetCode() + o.deptName()).toLowerCase()
                .contains(keyword.toLowerCase())) {
            return false;
        }
        return stateText.equals("全部状态") || stateText.equals(UiText.stateName(o.state()));
    }

    private static DefaultMutableTreeNode toNode(ActivityTree.Node node) {
        DefaultMutableTreeNode result = new DefaultMutableTreeNode(node);
        node.children().forEach(c -> result.add(toNode(c)));
        return result;
    }

    private void onSelect() {
        selectedIncident = null;
        Object selected = tree.getLastSelectedPathComponent();
        if (!(selected instanceof DefaultMutableTreeNode node)) {
            detail.setText("");
            return;
        }
        Object value = node.getUserObject();
        if (value instanceof org.chaosforge.repair.domain.RepairOrder order) {
            selectedRepairNo = order.repairNo();
            detail.setText(order.repairNo() + "  " + UiText.asset(order.assetCode()) + " / " + order.deptName() + "\n"
                    + "优先级 " + order.priority() + "；状态 " + UiText.stateName(order.state()) + "\n"
                    + "处置结论（草稿）：" + UiText.truncate(order.disposalNote(), 200) + "\n"
                    + "回写：" + order.syncState());
            return;
        }
        if (value instanceof ActivityTree.Node treeNode) {
            detail.setText(treeNode.nodeName() + "｜" + treeNode.activity().nodeState() + "\n"
                    + "等待人：" + UiText.truncate(treeNode.activity().waitingUser(), 60) + "\n"
                    + "已等待：" + UiText.waitTime(treeNode.waitedMinutes()) + "\n"
                    + "子节点：" + treeNode.childCount() + "；incident：" + treeNode.incidentCount()
                    + (NodeRenderer.isOverdue(treeNode) ? "（逾期）" : ""));
            if (!treeNode.incidents().isEmpty()) {
                selectedIncident = treeNode.incidents().get(0);
                selectedRepairNo = selectedIncident.repairNo();
                Incident i = selectedIncident;
                detail.append("\n\nincident " + i.incidentId() + "｜" + i.type() + "｜" + i.state()
                        + "\n原因：" + i.reason() + "\n注解：" + String.join("\n", i.annotations()));
            }
        }
    }

    private static final class NodeRenderer extends DefaultTreeCellRenderer {
        @Override public Component getTreeCellRendererComponent(JTree t, Object value, boolean selected,
                                                                boolean expanded, boolean leaf, int row, boolean focus) {
            super.getTreeCellRendererComponent(t, value, selected, expanded, leaf, row, focus);
            setFont(Tokens.FONT_SM);
            setBackground(selected ? Tokens.PANEL_ALT : Tokens.BG);
            setTextNonSelectionColor(Tokens.TEXT);
            setTextSelectionColor(Tokens.TEXT);
            if (value instanceof DefaultMutableTreeNode node) {
                Object item = node.getUserObject();
                if (item instanceof org.chaosforge.repair.domain.RepairOrder order) {
                    setText(order.repairNo() + "  " + UiText.asset(order.assetCode()) + "  " + order.priority()
                            + "  " + UiText.stateName(order.state()));
                    setForeground(Tokens.priority(order.priority()));
                } else if (item instanceof ActivityTree.Node treeNode) {
                    setText(treeNode.nodeName() + "｜" + UiText.waitTime(treeNode.waitedMinutes())
                            + "｜等待 " + UiText.truncate(treeNode.activity().waitingUser(), 12)
                            + (treeNode.incidentCount() > 0 ? "  [失败×" + treeNode.incidentCount() + "]" : ""));
                    setForeground(NodeRenderer.isOverdue(treeNode) ? Tokens.DANGER : Tokens.TEXT);
                }
            }
            return this;
        }

        static boolean isOverdue(ActivityTree.Node node) {
            return node.waitedMinutes() > 60;
        }
    }
}
