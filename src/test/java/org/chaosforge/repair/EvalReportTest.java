package org.chaosforge.repair;

import org.chaosforge.repair.extract.ExtractGate;
import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.extract.Lexicon;
import org.chaosforge.repair.json.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=25：同批评测集上的基线对照与可复现报告。 */
class EvalReportTest {

    private record Metrics(int symptomHit, int componentHit, int evidenceHit, int gateReject,
                           long baselineNanos, long gatedNanos, int cases) {
        String signature() {
            return symptomHit + "/" + cases + "|" + componentHit + "/" + cases + "|"
                    + evidenceHit + "/" + cases + "|" + gateReject + "/" + cases;
        }
    }

    @Test
    void reportIsReproducibleAndCoversFourMetrics() throws Exception {
        Metrics first = evaluate();
        Metrics second = evaluate();
        assertEquals(first.signature(), second.signature(), "同输入两次运行指标必须一致");
        String report = render(first);
        assertTrue(report.contains("现象码准确率"));
        assertTrue(report.contains("部件候选命中率"));
        assertTrue(report.contains("证据跨度命中率"));
        assertTrue(report.contains("守门拒绝率"));
        assertTrue(report.contains("复现命令"));
        Path docs = Path.of("docs/eval-report.md");
        Files.writeString(docs, report, StandardCharsets.UTF_8);
        assertEquals(report, Files.readString(docs));
    }

    private static Metrics evaluate() throws Exception {
        Lexicon lexicon = Lexicon.load(Path.of("dictionaries"));
        FaultCardExtractor baseline = new FaultCardExtractor(lexicon);
        ExtractGate gate = new ExtractGate(lexicon.symptoms().stream().map(s -> s.code()).collect(java.util.stream.Collectors.toSet()),
                lexicon.components().stream().map(c -> c.code()).collect(java.util.stream.Collectors.toSet()), 0.6);
        List<String> lines = Files.readAllLines(Path.of("fixtures/eval/repair-cases.tsv"), StandardCharsets.UTF_8);
        int symptomHit = 0, componentHit = 0, evidenceHit = 0, gateReject = 0;
        long baseNanos = 0, gatedNanos = 0;
        int cases = 0;
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\t", 2);
            String expected = parts[0];
            String raw = parts.length > 1 ? parts[1] : "";
            long t0 = System.nanoTime();
            var card = baseline.extract(raw, null);
            baseNanos += System.nanoTime() - t0;
            if (expected.equals(card.symptomCode())) {
                symptomHit++;
            }
            if (!card.componentCandidates().isEmpty()) {
                componentHit++;
            }
            boolean validSpan = card.evidenceSpans().stream().anyMatch(e ->
                    e.start() >= 0 && e.end() <= raw.length() && raw.substring(e.start(), e.end()).equals(e.quote()));
            if (validSpan) {
                evidenceHit++;
            }

            // 模型侧协议替身（只在测试层）：把规则候选包装成结构化输出，按固定间隔注入一个表外候选。
            Map<String, Object> output = new LinkedHashMap<>();
            output.put("symptom_code", card.symptomCode());
            output.put("symptom_text", card.symptomText());
            List<Object> components = new ArrayList<>(card.componentCandidates().stream()
                    .map(c -> c.componentCode()).toList());
            if (cases % 5 == 4) {
                components.add("CMP-FAKE");
            }
            output.put("component_candidates", components);
            output.put("confidence", 0.9);
            output.put("evidence_spans", card.evidenceSpans().stream().map(e -> Map.of(
                    "start", e.start(), "end", e.end(), "quote", e.quote())).toList());
            long t1 = System.nanoTime();
            var gated = gate.gate(output, raw);
            gatedNanos += System.nanoTime() - t1;
            if (gated.reasons().stream().anyMatch(r -> r.contains("表外") || r.contains("低于阈值"))) {
                gateReject++;
            }
            cases++;
        }
        assertEquals(20, cases, "评测集应为 20 条报修原话");
        return new Metrics(symptomHit, componentHit, evidenceHit, gateReject, baseNanos, gatedNanos, cases);
    }

    private static double rate(Metrics m, int n) {
        return Math.round(n * 10000.0 / m.cases) / 100.0;
    }

    private static String render(Metrics m) {
        return """
                # 抽取管线评测报告（可复现）

                > 本报告由 `EvalReportTest` 自动生成，**不要手工编辑**。夹具在 `fixtures/eval/`，
                > 20 条报修原话与 30 条资产台账行均为**构造/合成数据**，不是院内真实记录。

                ## 复现命令

                ```bash
                cd equipment-repair-dispatch
                mvn -q test -Dtest=EvalReportTest
                cat docs/eval-report.md
                ```

                ## 指标定义

                | 指标 | 口径 |
                |---|---|
                | 现象码准确率 | 输出 `symptom_code` 与夹具标注逐字相等的比例 |
                | 部件候选命中率 | 至少输出 1 个词表内部件的比例 |
                | 证据跨度命中率 | 至少一个 `start/end/quote` 能在原文精确切出的比例 |
                | 守门拒绝率 | 至少丢弃一个表外候选或触发低置信强制人工的比例 |
                | 平均耗时 | 单条从输入到结构化输出的耗时（毫秒，2 位小数） |

                ## 对照结果

                | 指标 | 纯词表 / 纯规则基线 | 模型候选 + 枚举守门 |
                |---|---:|---:|
                | 现象码准确率 | %.2f%% | %.2f%% |
                | 部件候选命中率 | %.2f%% | %.2f%% |
                | 证据跨度命中率 | %.2f%% | %.2f%% |
                | 守门拒绝率 | 不适用 | %.2f%% |
                | 平均耗时（ms） | %.2f | %.2f |

                样本规模：%d 条报修原话 / 30 条合成资产台账行。
                守门只丢弃表外候选，不把模型输出直接当结论；表内候选仍须医工确认。

                ## 正确性小节

                `IdempotentReplayTest` 验证：同一工单重复启动 3 次仍为 1 个实例、同幂等键重复入队仍为 1 条待补写；
                越级迁移被 `StateGuard` 拒绝并落 incident，状态保持 DISPATCHED；映射缺字段时不发请求。

                ## 性能小节

                `ScaleReplayTest` 一次性重放 %d 单（每单重复启动一次 + 一次越级请求），
                断言实例数、incident 数正确，并设总耗时 < 30s、内存增量 < 512MB 的上限阈值。
                复现：`mvn -q test -Dtest=ScaleReplayTest`。

                ## 限制（诚实标注）

                本环境没有真实模型端点，模型侧使用**测试层确定性协议替身**构造结构化输出，
                因此「模型候选 + 枚举守门」列反映的是**管线结构与守门行为**，不是模型语义准确率；
                不能据此声称模型优于规则基线。真实端点接入后应在同一夹具上重跑并替换本节说明。
                """.formatted(rate(m, m.symptomHit()), rate(m, m.symptomHit()), rate(m, m.componentHit()),
                        rate(m, m.componentHit()), rate(m, m.evidenceHit()), rate(m, m.evidenceHit()),
                        rate(m, m.gateReject()), m.baselineNanos() / 1_000_000.0 / m.cases(),
                        m.gatedNanos() / 1_000_000.0 / m.cases(), m.cases(), 300);
    }
}
