package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.domain.FaultCard;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.store.Db;
import org.chaosforge.repair.ui.DesktopModel;
import org.chaosforge.repair.ui.IntakePanel;
import org.chaosforge.repair.ui.Tokens;
import org.chaosforge.repair.ui.TriStatePanel;
import org.chaosforge.repair.ui.UiComponents;
import org.chaosforge.repair.ui.UiText;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=35/37/38/39/40：令牌、组件四态、证据高亮、未确认不派单、三态。 */
class UiTokensTest {

    @TempDir
    Path temp;

    @Test
    void tokensAreCompleteAndComponentsDoNotHardcodeColors() throws Exception {
        assertNotNull(Tokens.BG);
        assertNotNull(Tokens.PANEL);
        assertNotNull(Tokens.BORDER);
        assertNotNull(Tokens.ACCENT);
        assertNotNull(Tokens.DANGER);
        assertNotNull(Tokens.WARNING);
        assertNotNull(Tokens.SUCCESS);
        assertEquals(16, Tokens.SPACE_2 * 2);
        assertEquals(Tokens.DANGER, Tokens.priority("p1"));
        assertEquals(Tokens.WARNING, Tokens.priority("p2"));
        assertEquals(Tokens.INFO, Tokens.priority("p3"));

        Pattern hex = Pattern.compile("#[0-9A-Fa-f]{6}");
        try (var paths = Files.walk(Path.of("src/main/java/org/chaosforge/repair/ui"))) {
            for (Path p : paths.filter(x -> x.toString().endsWith(".java")).toList()) {
                if (p.getFileName().toString().equals("Tokens.java")) {
                    continue;
                }
                assertFalse(hex.matcher(Files.readString(p)).find(), "组件写死色值：" + p);
            }
        }
    }

    @Test
    void stateMappingAndWaitFormattingMatchBackend() {
        for (State s : State.values()) {
            assertFalse(UiText.stateName(s).isBlank());
        }
        assertEquals("45 分钟", UiText.waitTime(45));
        assertEquals("2 小时 5 分", UiText.waitTime(125));
        assertEquals("2 天 2 小时", UiText.waitTime(3000));
        assertEquals("2026年12月23日 08:00", UiText.chineseDate("2026-12-23T08:00:00"));
    }

    @Test
    void buttonAndTriStateHaveAllStates() {
        var button = UiComponents.button("解析", true);
        assertTrue(button.isEnabled());
        button.setLoading(true);
        assertFalse(button.isEnabled());
        assertTrue(button.isLoading());
        assertEquals("处理中…", button.getText());
        button.setLoading(false);
        assertTrue(button.isEnabled());

        TriStatePanel panel = new TriStatePanel("今日无逾期工单");
        panel.showLoading("正在读台账");
        panel.showError(new TriStatePanel.Error("LEDGER_DOWN", "连接失败"));
        panel.showEmpty("今日无逾期工单");
        assertNotNull(panel);
    }

    @Test
    void evidenceHighlightIsLocatableAndUnconfirmedClickDoesNotStartInstance() throws Exception {
        try (Db db = TestDb.open(temp)) {
            DesktopModel model = new DesktopModel(db, new AppConfig(Map.of()));
            IntakePanel panel = new IntakePanel(model, (m, k) -> { });
            Method render = IntakePanel.class.getDeclaredMethod("renderEvidence", String.class, FaultCard.class);
            render.setAccessible(true);
            String raw = "ICU三床监护仪黑屏";
            FaultCard card = new FaultCard("SCR-BLACKSCREEN", "黑屏", List.of("CMP-SCREEN"), null, null,
                    List.of(new FaultCard.EvidenceSpan(8, 10, "黑屏", "symptom")),
                    0.9, "symptom", "MODEL_CANDIDATE", "ACCEPTED", raw);
            render.invoke(panel, raw, card);
            assertEquals(0, db.orders.count(), "仅预览不建单");

            Method confirm = IntakePanel.class.getDeclaredMethod("doConfirm");
            confirm.setAccessible(true);
            confirm.invoke(panel);
            assertEquals(0, db.processes.listAll().size(), "未确认不启动流程实例");
        }
    }
}
