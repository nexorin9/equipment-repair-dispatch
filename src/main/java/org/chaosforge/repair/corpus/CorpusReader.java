package org.chaosforge.repair.corpus;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 取数适配层 · 形态一：院内语料目录（文件投递形态）。
 *
 * <p>语料来自仓库根的 domain/corpus，每份文件带一份 .meta.json（文号 / 标题 / 发文机关）。
 * 本适配层负责三件在真实语料上必然踩到的事：
 *
 * <ol>
 *   <li><b>编码回退</b>：语料有 UTF-8，也有 GB18030（GBK）原文，按 UTF-8 → GB18030 顺序尝试解码；</li>
 *   <li><b>下载期损毁回退</b>：部分 .txt 在抓取时已被按错误编码落盘（正文变成替换字符），
 *       此时改用同名的 .html 原文，并在产物里标记 degraded=true；</li>
 *   <li><b>格式回退</b>：PDF / docx 没有纯文本，直接跳过并计入 skipped，不假装读到了。</li>
 * </ol>
 */
public final class CorpusReader {

    /** 解码结果：正文 + 是否降级。 */
    public record Decoded(String text, boolean degraded, String from) {
    }

    private static final Pattern UFFFD = Pattern.compile("�");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]+>");

    private final Path corpusDir;

    public CorpusReader(Path corpusDir) {
        this.corpusDir = corpusDir;
    }

    public Path corpusDir() {
        return corpusDir;
    }

    /** 列出全部带元数据的语料文件（按目录名排序，保证产物顺序稳定）。 */
    public List<Path> metaFiles() {
        if (!Files.isDirectory(corpusDir)) {
            return List.of();
        }
        try (var stream = Files.walk(corpusDir, 3)) {
            return stream.filter(p -> p.getFileName().toString().endsWith(".meta.json"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** 读一份语料；正文不可得时返回 null（并在 skipped 里计数）。 */
    public CorpusDoc read(Path metaFile) {
        Map<String, Object> meta = readMeta(metaFile);
        String stem = metaFile.toString().substring(0, metaFile.toString().length() - ".meta.json".length());
        Path txt = Path.of(stem + ".txt");
        Path html = Path.of(stem + ".html");

        Decoded decoded = null;
        if (Files.isRegularFile(txt)) {
            Decoded d = decodeTxt(txt);
            if (d != null) {
                decoded = d;
            }
        }
        if (decoded == null && Files.isRegularFile(html)) {
            Decoded d = decodeHtml(html);
            if (d != null) {
                decoded = d;
            }
        }
        if (decoded == null) {
            return null;
        }

        Path body = decoded.from().equals("html") ? html : txt;
        return new CorpusDoc(
                str(meta.get("doc_no")),
                str(meta.get("title")),
                str(meta.get("issuer")),
                meta.get("year") instanceof Number n ? n.intValue() : null,
                body,
                metaFile,
                decoded.text(),
                decoded.from(),
                decoded.degraded());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMeta(Path metaFile) {
        try (Reader r = Files.newBufferedReader(metaFile, StandardCharsets.UTF_8)) {
            Object o = new Yaml().load(r);
            return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        } catch (IOException | RuntimeException e) {
            return Map.of();
        }
    }

    /** 读 .txt：UTF-8 → GB18030；若仍含大量替换字符视为抓取期损毁，返回 null 以便回退到 html。 */
    private Decoded decodeTxt(Path txt) {
        byte[] raw;
        try {
            raw = Files.readAllBytes(txt);
        } catch (IOException e) {
            return null;
        }
        String text = decodeBytes(raw);
        if (text == null) {
            return null;
        }
        if (UFFFD.matcher(text).find()) {
            return null; // 抓取期编码丢失，正文已损毁 → 交给 html 回退
        }
        return new Decoded(text, false, "txt");
    }

    /** 读 .html：解码后剥标签，保留换行以便切条款。 */
    private Decoded decodeHtml(Path html) {
        byte[] raw;
        try {
            raw = Files.readAllBytes(html);
        } catch (IOException e) {
            return null;
        }
        String text = decodeBytes(raw);
        if (text == null) {
            return null;
        }
        String stripped = TAG.matcher(text).replaceAll("\n")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
        if (UFFFD.matcher(stripped).find()) {
            return null;
        }
        return new Decoded(stripped, true, "html");
    }

    /** UTF-8 优先，失败回退 GB18030（GBK 超集）。 */
    private String decodeBytes(byte[] raw) {
        for (Charset cs : new Charset[]{StandardCharsets.UTF_8, charset("GB18030")}) {
            try {
                var dec = cs.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
                return dec.decode(java.nio.ByteBuffer.wrap(raw)).toString();
            } catch (Exception ignored) {
                // 换下一个字符集
            }
        }
        return null;
    }

    private static Charset charset(String name) {
        try {
            return Charset.forName(name);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            return StandardCharsets.UTF_8;
        }
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** 统计：语料目录里有多少份元数据、其中多少份正文可读、多少份降级。 */
    public record CorpusStats(int total, int readable, int degraded, int skipped) {
    }

    public CorpusStats stats() {
        int total = 0;
        int readable = 0;
        int degraded = 0;
        int skipped = 0;
        for (Path meta : metaFiles()) {
            total++;
            CorpusDoc doc = read(meta);
            if (doc == null) {
                skipped++;
            } else {
                readable++;
                if (doc.degraded()) {
                    degraded++;
                }
            }
        }
        return new CorpusStats(total, readable, degraded, skipped);
    }

    /** 把一批语料的条款汇总，供判定内核使用。 */
    public List<CorpusDoc> readAll() {
        List<CorpusDoc> out = new ArrayList<>();
        for (Path meta : metaFiles()) {
            CorpusDoc doc = read(meta);
            if (doc != null) {
                out.add(doc);
            }
        }
        return out;
    }

    /** 去掉 U+FFFD 的替换字符统计，用于体检输出。 */
    public static int replacementCharCount(String text) {
        Matcher m = UFFFD.matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }
}
