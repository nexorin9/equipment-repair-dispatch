package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.corpus.Clause;
import org.chaosforge.repair.corpus.ClauseSplitter;
import org.chaosforge.repair.corpus.CorpusDoc;
import org.chaosforge.repair.corpus.CorpusReader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 条款切分：对着真实语料验证切出来的条款号、正文与原文一致。
 */
@DisplayName("条款切分：真实语料 → 可引用的条款单元")
class ClauseSplitterTest {

    @Test
    @DisplayName("核心制度 18 项：切出「七、急危重患者抢救制度·2」且正文逐字来自原文")
    void splitsCoreSystems() {
        CorpusReader reader = new CorpusReader(AppConfig.fromEnv().corpusDir());
        Path meta = reader.metaFiles().stream()
                .filter(p -> p.getFileName().toString().contains("core_systems_18"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("语料里找不到 core_systems_18"));
        CorpusDoc doc = reader.read(meta);
        assertTrue(doc != null, "核心制度语料读不出来");
        ClauseSplitter splitter = new ClauseSplitter();
        List<Clause> clauses = splitter.split(doc).clauses();
        assertTrue(clauses.size() > 100, "切出的条款太少：" + clauses.size());

        Clause target = clauses.stream()
                .filter(c -> c.clauseRef().equals("七、急危重患者抢救制度·2"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没切出「七、急危重患者抢救制度·2」"));
        assertTrue(target.text().contains("确保各单元抢救设备和药品可用"), "条款正文与原文不符：" + target.text());
        assertTrue(doc.textBody().contains(target.text().substring(0, 12)), "条款正文必须逐字来自原文");
        assertEquals("国卫医发〔2018〕8号", target.docNo());
    }

    @Test
    @DisplayName("病历书写基本规范：.txt 抓取期编码损毁时回退到 .html 原件")
    void fallsBackToHtmlWhenTxtDegraded() {
        CorpusReader reader = new CorpusReader(AppConfig.fromEnv().corpusDir());
        Path meta = reader.metaFiles().stream()
                .filter(p -> p.getFileName().toString().contains("mr_writing_spec_2010"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("语料里找不到 mr_writing_spec_2010"));
        CorpusDoc doc = reader.read(meta);
        assertTrue(doc != null, "病历书写语料读不出来");
        assertTrue(doc.degraded(), "该语料的 .txt 已损毁，应当降级读 .html");
        assertFalse(doc.textBody().contains("�"), "回退后的正文不应含替换字符");
        assertTrue(doc.textBody().contains("病历书写应当客观"), "回退后的正文内容不对");
    }

    @Test
    @DisplayName("语料读取：PDF 等无正文格式计入跳过，不假装读到")
    void skipsBinaryOnlyDocs() {
        CorpusReader reader = new CorpusReader(AppConfig.fromEnv().corpusDir());
        CorpusReader.CorpusStats stats = reader.stats();
        assertTrue(stats.total() > 30, "语料份数异常：" + stats.total());
        assertTrue(stats.readable() > 0);
        assertTrue(stats.skipped() > 0, "PDF/docx 语料应计入跳过");
    }
}
