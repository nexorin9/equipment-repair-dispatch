package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.config.RuleBook;
import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.extract.Lexicon;
import org.chaosforge.repair.intake.IntakeService;
import org.chaosforge.repair.rules.PriorityJudge;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 报修解析：工单号与幂等键的稳定性、词表命中、优先级判定与依据。
 */
@DisplayName("报修解析：原话 → 故障卡 + 优先级 + 依据")
class IntakeIdempotencyTest {

    private static Path fixture(String name) {
        return Paths.get("fixtures/inbox").resolve(name);
    }

    @Test
    @DisplayName("同一句原话重复投递得到同一工单号（幂等前提）")
    void repairNoIsStable() {
        String no1 = IntakeService.generateRepairNo("ICU 3床 监护仪", "3床监护仪黑屏，重启还是黑");
        String no2 = IntakeService.generateRepairNo("ICU 3床 监护仪", "3床监护仪黑屏，重启还是黑");
        String no3 = IntakeService.generateRepairNo("ICU 3床 监护仪", "3床监护仪黑屏，重启还是黑，屏幕没信号");
        assertEquals(no1, no2);
        assertNotEquals(no1, no3);
        assertTrue(no1.matches("REQ-[A-Z0-9]{8}"), "工单号格式不对：" + no1);
    }

    @Test
    @DisplayName("幂等键 = sha256(asset_code|reported_at)，同一入参稳定")
    void idempotencyKeyIsStable() {
        String k1 = IntakeService.idempotencyKey("DEV-MONITOR", "2026-11-17T02:41:00");
        String k2 = IntakeService.idempotencyKey("DEV-MONITOR", "2026-11-17T02:41:00");
        assertEquals(k1, k2);
        assertEquals(64, k1.length(), "应为 sha256 十六进制串");
        assertNotEquals(k1, IntakeService.idempotencyKey("DEV-MONITOR", "2026-11-17T02:42:00"));
    }

    @Test
    @DisplayName("GBK 投递文件能被读出（编码回退）")
    void readsGbkFixture() throws Exception {
        IntakeService.RepairRequest req = IntakeService.parseRequest(fixture("2026-11-17-lab-fridge-gbk.txt"));
        assertTrue(req.rawText().contains("冷藏箱不制冷"), "GBK 样例未解出：" + req.rawText());
        assertEquals("REQ-2H8V6CYM", req.repairNo());
    }

    @Test
    @DisplayName("ICU 监护仪黑屏：词表命中 → p2，依据指向查对制度")
    void icuMonitorIsP2() throws Exception {
        AppConfig config = AppConfig.fromEnv();
        Lexicon lexicon = Lexicon.load(config.dictDir());
        FaultCardExtractor extractor = new FaultCardExtractor(lexicon);
        RuleBook rules = RuleBook.load(config.rulesFile());
        PriorityJudge priority = new PriorityJudge(rules);

        IntakeService.RepairRequest req = IntakeService.parseRequest(fixture("2026-11-17-icu-3bed-monitor.txt"));
        var card = extractor.extract(req.rawText(), req.assetHint());
        assertEquals("SCR-BLACKSCREEN", card.symptomCode());
        assertEquals("monitoring", card.tier());
        assertTrue(card.componentCandidates().stream().anyMatch(c -> c.componentCode().equals("CMP-SCREEN")),
                "应命中显示屏部件候选：" + card.componentCandidates());
        assertTrue(card.evidenceSpans().stream().anyMatch(e -> e.quote().equals("黑屏")),
                "证据句应能定位到原文：" + card.evidenceSpans());

        var decision = priority.decide(card.tier(), card.symptomCode());
        assertEquals("p2", decision.priority());
        assertEquals("国卫医发〔2018〕8号", decision.basisDocNo());
        assertEquals("十、查对制度·1", decision.basisClauseRef());
    }

    @Test
    @DisplayName("急诊除颤仪报警：抢救类设备不可用 → p1")
    void defibIsP1() throws Exception {
        AppConfig config = AppConfig.fromEnv();
        Lexicon lexicon = Lexicon.load(config.dictDir());
        FaultCardExtractor extractor = new FaultCardExtractor(lexicon);
        PriorityJudge priority = new PriorityJudge(new RuleBookProbe().rules(config));

        IntakeService.RepairRequest req = IntakeService.parseRequest(fixture("2026-11-17-ed-defib-alarm.txt"));
        var card = extractor.extract(req.rawText(), req.assetHint());
        assertEquals("critical", card.tier());
        assertEquals("SCR-ALARM", card.symptomCode());
        var decision = priority.decide(card.tier(), card.symptomCode());
        assertEquals("p1", decision.priority());
        assertEquals("七、急危重患者抢救制度·2", decision.basisClauseRef());
    }

    @Test
    @DisplayName("打印机：辅助类 → p4；冷藏箱不制冷：一般诊疗 → p3")
    void otherPriorities() throws Exception {
        AppConfig config = AppConfig.fromEnv();
        Lexicon lexicon = Lexicon.load(config.dictDir());
        FaultCardExtractor extractor = new FaultCardExtractor(lexicon);
        PriorityJudge priority = new PriorityJudge(new RuleBookProbe().rules(config));

        var printer = extractor.extract(
                IntakeService.parseRequest(fixture("2026-11-17-office-printer.txt")).rawText(), "行政楼三楼 打印机");
        assertEquals("auxiliary", printer.tier());
        assertEquals("p4", priority.decide(printer.tier(), printer.symptomCode()).priority());

        var fridge = extractor.extract(
                IntakeService.parseRequest(fixture("2026-11-17-lab-fridge-gbk.txt")).rawText(), "检验科 药品冷藏箱");
        assertEquals("general", fridge.tier());
        assertEquals("p3", priority.decide(fridge.tier(), fridge.symptomCode()).priority());
    }

    @Test
    @DisplayName("投递样例目录里的文件都能解析")
    void allFixturesParse() throws Exception {
        try (var s = Files.list(Paths.get("fixtures/inbox"))) {
            var files = s.filter(p -> p.getFileName().toString().endsWith(".txt")).toList();
            assertTrue(files.size() >= 4, "样例数不足：" + files.size());
            for (Path f : files) {
                IntakeService.RepairRequest req = IntakeService.parseRequest(f);
                assertTrue(req.repairNo().startsWith("REQ-"), f + " 单号不对：" + req.repairNo());
                assertTrue(!req.rawText().isBlank(), f + " 原话为空");
            }
        }
    }

    /** 让测试能复用主代码的规则表加载方式。 */
    private static final class RuleBookProbe {
        RuleBook rules(AppConfig config) {
            return RuleBook.load(config.rulesFile());
        }
    }
}
