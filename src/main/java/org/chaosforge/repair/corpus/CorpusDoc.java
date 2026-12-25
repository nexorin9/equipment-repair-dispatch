package org.chaosforge.repair.corpus;

import java.nio.file.Path;

/**
 * 一份真实语料：元数据（文号 / 标题 / 发文机关）+ 正文来源。
 *
 * @param docNo       文号（来自同名 .meta.json 的 doc_no）
 * @param title       标题
 * @param issuer      发文机关
 * @param year        年份
 * @param sourceFile  正文文件（.txt 或 .html）
 * @param metaFile    元数据文件
 * @param textBody    正文文本（已按编码回退策略解出）
 * @param bodyFrom    正文实际取自哪个文件（"txt" / "html" / ""）
 * @param degraded    是否降级：txt 已损毁（下载期编码丢失）改用 html
 */
public record CorpusDoc(String docNo, String title, String issuer, Integer year,
                        Path sourceFile, Path metaFile, String textBody, String bodyFrom, boolean degraded) {
}
