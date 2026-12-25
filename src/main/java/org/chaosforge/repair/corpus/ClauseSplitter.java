package org.chaosforge.repair.corpus;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 条款切分：把规范原文切成「条 / 节 / 项」三级可引用的单元。
 *
 * <p>中文规范原文的编号体例不统一，本实现按真实语料里出现过的体例切：
 *
 * <ul>
 *   <li>{@code 第七条} —— 条例 / 规章体例；</li>
 *   <li>{@code 一、xxx} —— 「要点 / 通知」体例的节标题；</li>
 *   <li>{@code （一）} —— 节内小标题（如「（一）定义」「（二）基本要求」）；</li>
 *   <li>{@code 1.} —— 节内条目（同一行里也可能有多个）。</li>
 * </ul>
 *
 * <p>正文按原文逐字切片，不做空白归一，保证切出来的条款能在原文里逐字命中（溯源可核）。
 */
public final class ClauseSplitter {

    private static final String CN = "一二三四五六七八九十百零〇";

    private static final Pattern MARK = Pattern.compile(
            "(?<lead>^|[\\s　。；;、])"
                    + "(?:第(?<art>[" + CN + "\\d]+)条"
                    + "|第(?<chap>[" + CN + "\\d]+)章"
                    + "|(?<item>\\d{1,2})[\\.、](?=\\s|[^\\d])"
                    + "|（(?<sub>[" + CN + "]+)）"
                    + "|(?<head>[" + CN + "]+)、(?=[^\\d])"
                    + ")");

    /** 一个编号标记。 */
    private record Mark(int bodyStart, int markerEnd, String chap, String art, String head, String sub,
                       String item) {
    }

    /** 切分结果：条款列表 + 被丢弃的前言块数。 */
    public record Result(List<Clause> clauses, int preambleBlocks) {
    }

    public Result split(CorpusDoc doc) {
        String body = doc.textBody();
        String sourceRel = relativize(doc.sourceFile());
        List<Mark> marks = collect(body);
        if (marks.isEmpty()) {
            return new Result(List.of(), 0);
        }

        List<Clause> out = new ArrayList<>();
        String chapter = "";
        String section = "";
        int preamble = 0;
        for (int i = 0; i < marks.size(); i++) {
            Mark mk = marks.get(i);
            int start = mk.bodyStart();
            int end = (i + 1 < marks.size()) ? marks.get(i + 1).bodyStart() : body.length();
            if (end < start) {
                end = start;
            }
            String text = body.substring(start, end).strip();
            String ref;
            if (mk.chap() != null) {
                chapter = "第" + mk.chap() + "章";
                section = "";
                ref = chapter;
            } else if (mk.art() != null) {
                ref = "第" + mk.art() + "条";
            } else if (mk.head() != null) {
                int tailStart = Math.min(mk.markerEnd(), body.length());
                String tail = body.substring(tailStart, Math.min(tailStart + 60, body.length()));
                String title = tail.split("[（(。]")[0].strip();
                section = mk.head() + "、" + title;
                ref = section;
            } else if (mk.sub() != null) {
                ref = section.isEmpty() ? "（" + mk.sub() + "）" : section + "·（" + mk.sub() + "）";
            } else {
                ref = section.isEmpty() ? mk.item() : section + "·" + mk.item();
            }
            if (text.isEmpty() || ref.isBlank()) {
                preamble++;
                continue;
            }
            out.add(new Clause(doc.docNo(), sourceRel, ref, text));
        }
        return new Result(out, preamble);
    }

    private List<Mark> collect(String body) {
        List<Mark> marks = new ArrayList<>();
        Matcher m = MARK.matcher(body);
        while (m.find()) {
            int bodyStart = m.start("lead") + m.group("lead").length();
            marks.add(new Mark(bodyStart, m.end(), m.group("chap"), m.group("art"), m.group("head"),
                    m.group("sub"), m.group("item")));
        }
        return marks;
    }

    private static String relativize(Path p) {
        String s = p.toString().replace('\\', '/');
        int idx = s.indexOf("domain/");
        return idx >= 0 ? s.substring(idx) : s;
    }
}
