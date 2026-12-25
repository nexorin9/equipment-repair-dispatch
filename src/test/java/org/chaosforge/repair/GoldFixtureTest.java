package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.config.RuleBook;
import org.chaosforge.repair.corpus.CorpusDoc;
import org.chaosforge.repair.corpus.CorpusReader;
import org.chaosforge.repair.rules.DutyJudge;
import org.chaosforge.repair.rules.Verdict;
import org.yaml.snakeyaml.Yaml;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 金标准对拍：fixtures/gold/gold_cases.jsonl 里每一条都是院内真实语料里的一段规范原文
 * （人工标注期望判定），本测试逐例断言：
 *
 * <ol>
 *   <li><b>溯源</b>：标注的原文必须能在所引语料文件里逐字命中（不允许标注与原文脱节）；</li>
 *   <li><b>判定</b>：判定内核给出的 duty / scope / applies / deadline / signoff 必须与人工标注一致，
 *       不一致时报用例编号与差异字段。</li>
 * </ol>
 *
 * <p>金标准只来自 domain/corpus 的真实文件，不来自被测规则的任何输出。
 */
@DisplayName("金标准对拍：真实条款 → 规范义务判定")
class GoldFixtureTest {

    private static final Path GOLD = Paths.get("fixtures/gold/gold_cases.jsonl");
    private static final int MIN_CASES = 50;
    private static final int MIN_NEGATIVES = 20;

    private static List<Map<String, Object>> cases;
    private static DutyJudge judge;

    @BeforeAll
    static void load() throws IOException {
        assertTrue(Files.isRegularFile(GOLD), "金标准夹具缺失：" + GOLD.toAbsolutePath());
        cases = new ArrayList<>();
        for (String line : Files.readAllLines(GOLD, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> m = new Yaml().load(line);
            cases.add(m);
        }
        RuleBook rules = RuleBook.load(AppConfig.fromEnv().rulesFile());
        judge = new DutyJudge(rules);
    }

    @Test
    @DisplayName("金标准规模与构成：≥50 例、≥20 例负样本、每例带来源文件与文号")
    void goldSetShape() {
        assertTrue(cases.size() >= MIN_CASES, "金标准例数不足：" + cases.size() + " < " + MIN_CASES);
        int negatives = 0;
        for (Map<String, Object> c : cases) {
            String label = String.valueOf(c.get("label"));
            if (label.contains("负样本")) {
                negatives++;
            }
            assertNotNull(c.get("source_file"), c.get("case_id") + " 缺 source_file");
            assertNotNull(c.get("doc_no"), c.get("case_id") + " 缺 doc_no（文号）");
            assertNotNull(c.get("clause_ref"), c.get("case_id") + " 缺 clause_ref");
            assertNotNull(c.get("input"), c.get("case_id") + " 缺 input");
            assertNotNull(c.get("expect"), c.get("case_id") + " 缺 expect");
            assertTrue(String.valueOf(c.get("doc_no")).length() > 3, c.get("case_id") + " 文号过短");
        }
        assertTrue(negatives >= MIN_NEGATIVES, "负样本不足：" + negatives + " < " + MIN_NEGATIVES);
    }

    @Test
    @DisplayName("溯源：每条标注原文必须逐字命中所引语料文件")
    void provenance() {
        CorpusReader reader = new CorpusReader(AppConfig.fromEnv().corpusDir());
        Map<String, CorpusDoc> docs = new LinkedHashMap<>();
        for (Path meta : reader.metaFiles()) {
            CorpusDoc doc = reader.read(meta);
            if (doc != null) {
                docs.put(doc.sourceFile().toString().replace('\\', '/').substring(
                        doc.sourceFile().toString().replace('\\', '/').indexOf("domain/")), doc);
            }
        }
        for (Map<String, Object> c : cases) {
            String id = String.valueOf(c.get("case_id"));
            String source = String.valueOf(c.get("source_file"));
            String input = String.valueOf(c.get("input"));
            CorpusDoc doc = docs.get(source);
            assertNotNull(doc, id + " 的 source_file 在语料目录里找不到：" + source);
            assertTrue(normalize(doc.textBody()).contains(normalize(input)),
                    id + " 的 input 未在原文逐字命中：" + source + " / " + truncate(input));
        }
    }

    @Test
    @DisplayName("逐例对拍：判定结果必须与人工标注一致")
    void judgeMatchesGold() {
        List<String> failures = new ArrayList<>();
        for (Map<String, Object> c : cases) {
            String id = String.valueOf(c.get("case_id"));
            String input = String.valueOf(c.get("input"));
            @SuppressWarnings("unchecked")
            Map<String, Object> expect = (Map<String, Object>) c.get("expect");
            Verdict actual = judge.judge(input, String.valueOf(c.get("doc_no")),
                    String.valueOf(c.get("clause_ref")), String.valueOf(c.get("source_file")));

            check(failures, id, "duty", expect.get("duty"), actual.duty());
            check(failures, id, "scope", expect.get("scope"), actual.scope());
            check(failures, id, "applies_to_repair_order", expect.get("applies_to_repair_order"),
                    actual.appliesToRepairOrder());
            check(failures, id, "deadline_minutes", expect.get("deadline_minutes"), actual.deadlineMinutes());
            check(failures, id, "signoff_required", expect.get("signoff_required"), actual.signoffRequired());
        }
        assertTrue(failures.isEmpty(), "金标准对拍不一致 " + failures.size() + " 处：\n" + String.join("\n", failures));
    }

    @Test
    @DisplayName("负样本必须真的判不出或不承接")
    void negativesAreRejected() {
        for (Map<String, Object> c : cases) {
            if (!String.valueOf(c.get("label")).contains("负样本")) {
                continue;
            }
            String id = String.valueOf(c.get("case_id"));
            Verdict v = judge.judge(String.valueOf(c.get("input")), String.valueOf(c.get("doc_no")),
                    String.valueOf(c.get("clause_ref")), String.valueOf(c.get("source_file")));
            assertFalse(v.isPositive(), id + " 标注为负样本，但判定为承接工单：" + v);
        }
    }

    private static void check(List<String> failures, String id, String field, Object expect, Object actual) {
        String e = expect == null ? "null" : String.valueOf(expect);
        String a = actual == null ? "null" : String.valueOf(actual);
        if (!e.equals(a)) {
            failures.add(id + " 字段 " + field + " 期望 " + e + "，实际 " + a);
        }
    }

    private static String normalize(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (!Character.isWhitespace(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String truncate(String s) {
        return s.length() <= 80 ? s : s.substring(0, 80) + "…";
    }
}
