package org.chaosforge.repair.ui;

import org.chaosforge.repair.store.Db;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.Font;

/** 主窗口：左侧导航 + 右侧内容 + 底部状态条三段；两个尺寸档位均可调整布局。 */
public final class MainFrame extends JFrame {

    private final DesktopModel model;
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final DashboardPanel dashboard;
    private final IntakePanel intake;
    private final TreePanel tree;
    private final TodoPanel todo;
    private final JList<String> nav = new JList<>();
    private final JLabel jobState = new JLabel("作业运行中");
    private final JLabel ledgerState = new JLabel("台账接口：未配置");
    private final JLabel counts = new JLabel("在途 0 / 逾期 0 / 待验收 0 / 回写未完成 0");
    private final UiComponents.ToastHost toastHost = new UiComponents.ToastHost();

    public MainFrame(DesktopModel model) {
        super("医疗设备报修调度 · 值班工作台");
        this.model = model;
        setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
        getContentPane().setBackground(Tokens.BG);
        setSize(1280, 768);
        setMinimumSize(new Dimension(1024, 640));
        setLocationRelativeTo(null);

        UiComponents.ToastSink sink = toastHost::show;
        dashboard = new DashboardPanel(this::drill);
        intake = new IntakePanel(model, sink);
        tree = new TreePanel(model, sink);
        todo = new TodoPanel(model, sink);
        content.add(dashboard, "dashboard");
        content.add(intake, "intake");
        content.add(tree, "tree");
        content.add(todo, "todo");
        content.setBackground(Tokens.BG);

        DefaultListModel<String> navModel = new DefaultListModel<>();
        for (String item : new String[]{"值班总览", "报修录入", "在途工单树", "五类待办", "审计导出"}) {
            navModel.addElement(item);
        }
        nav.setModel(navModel);
        nav.setBackground(Tokens.PANEL);
        nav.setForeground(Tokens.TEXT);
        nav.setFont(Tokens.FONT_BASE);
        nav.setFixedCellHeight(Tokens.ROW_CLICKABLE);
        nav.setFixedCellWidth(180);
        nav.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && nav.getSelectedIndex() >= 0) {
                showView(nav.getSelectedIndex());
            }
        });
        JPanel left = new JPanel(new BorderLayout());
        left.setBackground(Tokens.PANEL);
        left.add(new JScrollPane(nav), BorderLayout.CENTER);

        JTabbedPane audit = auditTab(sink);
        JPanel holder = new JPanel(new BorderLayout());
        holder.setBackground(Tokens.BG);
        holder.add(content, BorderLayout.CENTER);
        holder.add(audit, BorderLayout.SOUTH);
        audit.setVisible(false);
        add(left, BorderLayout.WEST);
        add(holder, BorderLayout.CENTER);

        JPanel status = new JPanel(new java.awt.GridLayout(1, 3));
        status.setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_1, Tokens.SPACE_3,
                Tokens.SPACE_1, Tokens.SPACE_3));
        for (JLabel label : new JLabel[]{jobState, ledgerState, counts}) {
            label.setFont(Tokens.FONT_XS);
            label.setForeground(Tokens.TEXT_SECOND);
            status.add(label);
        }
        add(status, BorderLayout.SOUTH);
        setJMenuBar(menuBar());
        getLayeredPane().add(toastHost, Integer.MAX_VALUE);
        toastHost.setBounds(340, 640, 480, 48);
        nav.setSelectedIndex(0);
        refreshAll();
    }

    private JTabbedPane auditTab(UiComponents.ToastSink sink) {
        // 审计导出面板以折叠抽屉形式挂在主窗口底部，避免与主内容争抢视觉权重。
        JTabbedPane pane = new JTabbedPane();
        pane.setFont(Tokens.FONT_SM);
        pane.setBackground(Tokens.PANEL);
        pane.setForeground(Tokens.TEXT);
        JTextArea info = new JTextArea("审计导出：在命令行执行 audit --repair <单号> 或 audit --batch --from --to，\n"
                + "产物落 out/audit/，三链合一且默认脱敏。", 3, 60);
        info.setEditable(false);
        info.setBackground(Tokens.PANEL);
        info.setForeground(Tokens.TEXT_SECOND);
        info.setFont(Tokens.FONT_SM);
        pane.addTab("审计导出", new JScrollPane(info));
        return pane;
    }

    private JMenuBar menuBar() {
        JMenuBar bar = new JMenuBar();
        bar.setBackground(Tokens.PANEL);
        bar.setForeground(Tokens.TEXT);
        JMenu file = new JMenu("文件");
        JMenuItem refresh = new JMenuItem("刷新数据");
        refresh.addActionListener(e -> refreshAll());
        JMenuItem exit = new JMenuItem("退出");
        exit.addActionListener(e -> SwingUtilities.getWindowAncestor(this).dispose());
        file.add(refresh);
        file.add(exit);
        JMenu jobs = new JMenu("作业");
        JMenuItem pause = new JMenuItem("暂停作业");
        JMenuItem resume = new JMenuItem("恢复作业");
        pause.addActionListener(e -> setJobsPaused(true));
        resume.addActionListener(e -> setJobsPaused(false));
        jobs.add(pause);
        jobs.add(resume);
        JMenu help = new JMenu("帮助");
        JMenuItem about = new JMenuItem("关于");
        about.addActionListener(e -> javax.swing.JOptionPane.showMessageDialog(this,
                "本地值班工作台：工作态在 SQLite，权威源是资产台账。\n"
                        + "模型候选与规则派生都不是结论；验收签字是唯一回写触发点。"));
        help.add(about);
        bar.add(file);
        bar.add(jobs);
        bar.add(help);
        return bar;
    }

    private void drill(int index) {
        int[] mapping = {0, 1, 2, 3, 2};
        showView(mapping[Math.max(0, Math.min(mapping.length - 1, index))]);
        if (index == 1) {
            nav.setSelectedIndex(2);
        } else if (index == 3) {
            nav.setSelectedIndex(3);
        }
    }

    public void showView(int index) {
        String[] names = {"dashboard", "intake", "tree", "todo", "dashboard"};
        int safe = Math.max(0, Math.min(names.length - 1, index));
        if (nav.getSelectedIndex() != safe) {
            nav.setSelectedIndex(safe);
        }
        cards.show(content, names[safe]);
        if (index == 2) {
            tree.refresh();
        } else if (index == 3) {
            todo.refresh();
        }
    }

    public void refreshAll() {
        SwingUtilities.invokeLater(() -> {
            dashboard.update(model.cards());
            var s = model.snapshot();
            counts.setText("在途 " + s.active() + " / 逾期 " + s.overdue() + " / 待验收 "
                    + s.pendingVerification() + " / 回写未完成 " + s.pendingWriteback());
            ledgerState.setText("台账接口：" + (model.ledgerConfigured() ? "已配置" : "未配置（资产未校验）"));
            tree.refresh();
            todo.refresh();
        });
    }

    public void setJobsPaused(boolean paused) {
        jobState.setText(paused ? "作业已暂停" : "作业运行中");
        toastHost.show(paused ? "定时作业已暂停" : "定时作业已恢复", UiComponents.Kind.INFO);
    }

    public String trayHint() {
        var s = model.snapshot();
        return "逾期 " + s.overdue() + " 单｜待验收 " + s.pendingVerification() + " 单";
    }

    public void toast(String message, UiComponents.Kind kind) {
        toastHost.show(message, kind);
    }
}
