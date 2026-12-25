package org.chaosforge.repair.ui;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.domain.Asset;
import org.chaosforge.repair.domain.FaultCard;
import org.chaosforge.repair.extract.ExtractGate;
import org.chaosforge.repair.extract.ExtractPipeline;
import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.extract.Lexicon;
import org.chaosforge.repair.ledger.AssetResolver;
import org.chaosforge.repair.ledger.EquipmentLedgerClient;
import org.chaosforge.repair.model.OpenAiCompatibleGateway;
import org.chaosforge.repair.model.OpenAiProvider;
import org.chaosforge.repair.model.ProviderRegistry;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 报修录入：原话 → 故障卡 → 医工确认 → 资产绑定 → 派单。确认前不启动实例。 */
public final class IntakePanel extends JPanel {

    private final DesktopModel model;
    private final UiComponents.ToastSink toast;
    private final JTextArea raw = new JTextArea(5, 30);
    private final JTextArea assetHint = new JTextArea(1, 16);
    private final JTextArea assignee = new JTextArea(1, 12);
    private final JTextPane evidence = new JTextPane();
    private final JLabel summary = new JLabel("尚未解析；模型候选只是建议，须医工确认。");
    private final JComboBox<String> assetChoices = new JComboBox<>();
    private final JList<String> recent = new JList<>();
    private final Deque<String> history = new ArrayDeque<>();
    private final UiComponents.LoadingButton parse = UiComponents.button("解析", true);
    private final UiComponents.LoadingButton confirm = UiComponents.button("确认并派单", true);
    private final TriStatePanel state = new TriStatePanel("粘贴一句报修原话后点「解析」；无模型时自动转人工录入。");

    private FaultCard current;
    private String currentRaw = "";

    public IntakePanel(DesktopModel model, UiComponents.ToastSink toast) {
        super(new BorderLayout(Tokens.SPACE_4, Tokens.SPACE_4));
        this.model = model;
        this.toast = toast;
        setBackground(Tokens.BG);
        setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_4, Tokens.SPACE_4,
                Tokens.SPACE_4, Tokens.SPACE_4));

        JPanel north = new JPanel(new GridLayout(3, 2, Tokens.SPACE_3, Tokens.SPACE_2));
        north.setOpaque(false);
        raw.setFont(Tokens.FONT_BASE);
        raw.setLineWrap(true);
        raw.setWrapStyleWord(true);
        raw.setBackground(Tokens.PANEL);
        raw.setForeground(Tokens.TEXT);
        assetHint.setFont(Tokens.FONT_SM);
        assetHint.setBackground(Tokens.PANEL);
        assetHint.setForeground(Tokens.TEXT);
        assignee.setFont(Tokens.FONT_SM);
        assignee.setBackground(Tokens.PANEL);
        assignee.setForeground(Tokens.TEXT);
        assetHint.setText("ICU 3床 监护仪");
        assignee.setText("工程师乙");
        north.add(labeled("报修原话（Ctrl+V 直贴）", new JScrollPane(raw)));
        north.add(labeled("资产指代 / 台账编码", assetHint));
        north.add(UiComponents.flow(Tokens.SPACE_2, parse, confirm));
        north.add(labeled("派单给", assignee));
        north.add(labeled("最近三条（双击重发）", new JScrollPane(recent)));
        north.add(labeled("资产候选（多命中须选定）", assetChoices));
        add(north, BorderLayout.NORTH);

        evidence.setEditable(false);
        evidence.setFont(Tokens.FONT_BASE);
        evidence.setBackground(Tokens.PANEL);
        evidence.setForeground(Tokens.TEXT);
        JScrollPane right = new JScrollPane(evidence);
        right.setBorder(BorderFactory.createTitledBorder("证据原句高亮"));
        JPanel detail = new JPanel(new BorderLayout());
        detail.setBackground(Tokens.PANEL);
        detail.add(right, BorderLayout.CENTER);
        detail.add(summary, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, state, detail);
        split.setResizeWeight(0.45);
        add(split, BorderLayout.CENTER);

        parse.addActionListener(e -> doParse());
        confirm.addActionListener(e -> doConfirm());
        recent.addListSelectionListener(e -> {
            String selected = recent.getSelectedValue();
            if (selected != null && !e.getValueIsAdjusting()) {
                raw.setText(selected);
            }
        });
        state.onRetry(this::doParse);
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

    private void doParse() {
        currentRaw = raw.getText();
        if (currentRaw.isBlank()) {
            state.showEmpty("原话为空，转人工录入；请先粘贴报修内容。");
            toast.toast("原话为空，已转人工录入", UiComponents.Kind.WARNING);
            return;
        }
        parse.setLoading(true);
        state.showLoading("正在解析报修原话…");
        SwingUtilities.invokeLater(() -> {
            try {
                AppConfig config = model.config();
                Lexicon lexicon = Lexicon.load(config.home().resolve("dictionaries"));
                var gateway = config.has(AppConfig.MODEL_BASE_URL)
                        ? new OpenAiCompatibleGateway(config,
                                new ProviderRegistry().register(new OpenAiProvider(config, new HttpTransport())),
                                model.db())
                        : new OpenAiCompatibleGateway(new AppConfig(java.util.Map.of()),
                                new HttpTransport(), model.db());
                double threshold = config.yamlDouble("extract.confidenceThreshold", 0.6);
                ExtractPipeline pipeline = new ExtractPipeline(gateway,
                        new ExtractGate(lexicon.symptoms().stream().map(Lexicon.Symptom::code).collect(Collectors.toSet()),
                                lexicon.components().stream().map(Lexicon.Component::code).collect(Collectors.toSet()),
                                threshold),
                        new FaultCardExtractor(lexicon), config, model.db());
                var result = pipeline.extract(currentRaw, assetHint.getText(), null, "REQ-PREVIEW");
                current = result.card();
                renderEvidence(currentRaw, current);
                summary.setText("现象：" + value(current.symptomText()) + "；部件：" + current.componentCandidates()
                        + "；置信度 " + current.confidence() + "（" + current.gateResult() + "）");
                if (current.isDegraded()) {
                    toast.toast("模型不可用，已转人工录入", UiComponents.Kind.WARNING);
                }
                resolveAssets();
                state.showContent(evidence);
            } catch (Exception e) {
                state.showError(new TriStatePanel.Error("EXTRACT_FAILED", e.getMessage()));
                toast.toast("解析失败：" + e.getMessage(), UiComponents.Kind.ERROR);
            } finally {
                parse.setLoading(false);
            }
        });
    }

    private void resolveAssets() {
        assetChoices.removeAllItems();
        if (!model.ledgerConfigured()) {
            assetChoices.addItem("资产未校验（台账未配置，须人工复核）");
            return;
        }
        try {
            var client = new EquipmentLedgerClient(model.config(), new HttpTransport(), RetryPolicy.defaults(),
                    new FieldMapper(model.config().home().resolve("config/field-mapping.yaml")), model.db());
            AssetResolver resolver = new AssetResolver();
            AssetResolver.Resolution resolution = resolver.resolve(assetHint.getText(),
                    client.listAssets(assetHint.getText()));
            if (resolution.candidates().isEmpty()) {
                assetChoices.addItem("未匹配到资产，须人工复核");
            } else {
                resolution.candidates().forEach(a -> assetChoices.addItem(a.assetCode() + " / " + a.assetName()
                        + " / " + a.installSite()));
            }
        } catch (Exception e) {
            assetChoices.addItem("台账不可达：" + e.getMessage());
            toast.toast("台账不可达，派单照常但标注回写未完成", UiComponents.Kind.WARNING);
        }
    }

    private void doConfirm() {
        if (current == null) {
            toast.toast("请先解析并确认故障卡，确认前不启动流程实例", UiComponents.Kind.WARNING);
            return;
        }
        confirm.setLoading(true);
        SwingUtilities.invokeLater(() -> {
            try {
                String selected = (String) assetChoices.getSelectedItem();
                String assetCode = selected == null ? "" : selected.split(" / ")[0];
                if (assetCode.contains("未匹配") || assetCode.contains("台账不可达") || assetCode.contains("资产未校验")) {
                    assetCode = "";
                }
                String priority = current.priorityHint() == null ? "p3" : current.priorityHint();
                var order = model.createOrder(currentRaw, assetHint.getText(), current, assetCode,
                        deptOf(assetHint.getText()), assignee.getText(), priority);
                history.addFirst(currentRaw);
                while (history.size() > 3) {
                    history.removeLast();
                }
                recent.setListData(history.toArray(String[]::new));
                toast.toast("已派单 " + order.repairNo()
                        + (model.ledgerConfigured() ? "" : "；回写未完成（台账未配置）"),
                        UiComponents.Kind.SUCCESS);
                state.showContent(evidence);
            } catch (Exception e) {
                toast.toast("派单失败：" + e.getMessage(), UiComponents.Kind.ERROR);
            } finally {
                confirm.setLoading(false);
            }
        });
    }

    private static String deptOf(String hint) {
        if (hint == null) {
            return "";
        }
        for (String token : hint.split("[\\s/]+")) {
            if (token.endsWith("科") || token.endsWith("室") || token.endsWith("病区")) {
                return token;
            }
        }
        return "";
    }

    private void renderEvidence(String text, FaultCard card) {
        evidence.setText("");
        StyledDocument doc = evidence.getStyledDocument();
        SimpleAttributeSet base = new SimpleAttributeSet();
        StyleConstants.setFontFamily(base, "Microsoft YaHei");
        StyleConstants.setFontSize(base, 14);
        StyleConstants.setForeground(base, Tokens.TEXT);
        try {
            doc.insertString(0, text, base);
            for (FaultCard.EvidenceSpan span : card.evidenceSpans()) {
                if (span.start() < 0 || span.end() > text.length() || span.start() >= span.end()) {
                    continue;
                }
                SimpleAttributeSet highlight = new SimpleAttributeSet();
                StyleConstants.setBackground(highlight, Tokens.ACCENT);
                StyleConstants.setForeground(highlight, Tokens.TEXT);
                doc.setCharacterAttributes(span.start(), span.end() - span.start(), highlight, false);
                evidence.setCaretPosition(span.start());
            }
        } catch (BadLocationException e) {
            toast.toast("证据高亮定位失败：" + e.getMessage(), UiComponents.Kind.WARNING);
        }
        evidence.setCaretPosition(0);
    }

    private static String value(String s) {
        return s == null || s.isBlank() ? "未识别（人工补充）" : s;
    }
}
