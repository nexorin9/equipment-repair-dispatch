package org.chaosforge.repair.corpus;

import java.nio.file.Path;

/**
 * 一条被切出来的真实条款。
 *
 * @param docNo      文号
 * @param sourceFile 语料文件（相对仓库根）
 * @param clauseRef  条款号（如「七、急危重患者抢救制度·2」或「第七条」）
 * @param text       条款正文（逐字取自语料原文）
 */
public record Clause(String docNo, String sourceFile, String clauseRef, String text) {
}
