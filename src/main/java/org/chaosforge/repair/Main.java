package org.chaosforge.repair;

import org.chaosforge.repair.audit.AuditExportService;
import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.config.RuleBook;
import org.chaosforge.repair.corpus.Clause;
import org.chaosforge.repair.corpus.ClauseSplitter;
import org.chaosforge.repair.corpus.CorpusDoc;
import org.chaosforge.repair.corpus.CorpusReader;
import org.chaosforge.repair.extract.FaultCardExtractor;
import org.chaosforge.repair.extract.Lexicon;
import org.chaosforge.repair.intake.IntakeService;
import org.chaosforge.repair.intake.SliceService;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.rules.DutyJudge;
import org.chaosforge.repair.rules.PriorityJudge;
import org.chaosforge.repair.rules.Verdict;
import org.chaosforge.repair.store.WorkStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 命令行入口。三个子命令：
 *
 * <ul>
 *   <li>{@code basis} —— 读院内真实语料（domain/corpus）→ 逐条判定规范义务 → 落 out/basis-index.json 与 .csv；</li>
 *   <li>{@code intake} —— 读报修原话（投递目录 inbox/）→ 故障卡 + 优先级 + 依据 → 落 out/fault-card-*.json 与 out/dispatch-board.csv；</li>
 *   <li>{@code doctor} —— 自检：配置 / 语料 / 依赖 / 产物目录，缺项给可执行修复提示。</li>
 * </ul>
 */
public final class Main {

    private final AppConfig config;
    private final PrintStream out;

    public Main(AppConfig config, PrintStream out) {
        this.config = config;
        this.out = out;
    }

    public static void main(String[] args) {
        AppConfig config = AppConfig.fromEnv();
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        int code = new Main(config, out).run(args);
        System.exit(code);
    }

    /** 执行一条命令；返回进程退出码。 */
    public int run(String[] args) {
        if (args.length == 0) {
            usage(out);
            return 2;
        }
        String cmd = args[0];
        int optionFrom = 1;
        if ("--slice".equals(cmd) && args.length > 1) {
            // 兼容 task.json 中的 Main --slice intake / --slice dispatch 写法。
            cmd = "slice";
            optionFrom = 2;
        }
        Map<String, String> opts = parseOptions(args, optionFrom);
        if ("slice".equals(cmd) && optionFrom == 2) {
            opts.put("slice", args[1]);
        }
        try {
            switch (cmd) {
                case "basis" -> {
                    basis(opts);
                    return 0;
                }
                case "intake" -> {
                    intake(opts);
                    return 0;
                }
                case "slice" -> {
                    slice(opts);
                    return 0;
                }
                case "audit" -> {
                    audit(opts);
                    return 0;
                }
                case "doctor" -> {
                    doctor();
                    return 0;
                }
                case "help", "--help", "-h" -> {
                    usage(out);
                    return 0;
                }
                default -> {
                    out.println("未知子命令：" + cmd);
                    usage(out);
                    return 2;
                }
            }
        } catch (AppConfig.ConfigException e) {
            out.println("[配置缺失] " + e.getMessage());
            return 3;
        } catch (Exception e) {
            out.println("[运行失败] " + e.getClass().getSimpleName() + "：" + e.getMessage());
            return 1;
        }
    }

    // ------------------------------------------------------------------ basis

    private void basis(Map<String, String> opts) throws IOException {
        Path corpusDir = config.corpusDir();
        if (!Files.isDirectory(corpusDir)) {
            throw new AppConfig.ConfigException("语料目录不存在：" + corpusDir
                    + "；请在仓库的 round 目录下执行，或用 CORPUS_DIR 指定 domain/corpus 路径。");
        }
        RuleBook rules = RuleBook.load(config.rulesFile());
        CorpusReader reader = new CorpusReader(corpusDir);
        ClauseSplitter splitter = new ClauseSplitter();
        DutyJudge judge = new DutyJudge(rules);

        List<CorpusDoc> docs = reader.readAll();
        List<Clause> clauses = new ArrayList<>();
        for (CorpusDoc doc : docs) {
            clauses.addAll(splitter.split(doc).clauses());
        }

        Path outDir = config.ensureOutDir();
        try (WorkStore store = new WorkStore(config.workDb())) {
            Json.Arr arr = Json.arr();
            StringBuilder csv = new StringBuilder();
            csv.append("doc_no,source_file,clause_ref,duty,scope,applies_to_repair_order,deadline_minutes,signoff_required,reason\n");
            int positive = 0;
            int negative = 0;
            for (Clause c : clauses) {
                Verdict v = judge.judge(c.text(), c.docNo(), c.clauseRef(), c.sourceFile());
                store.saveBasisRow(new WorkStore.BasisRow(c.docNo(), c.sourceFile(), c.clauseRef(),
                        v.duty(), v.scope(), v.appliesToRepairOrder(), v.deadlineMinutes(), v.signoffRequired(), v.reason()));
                arr.add(Json.obj()
                        .put("doc_no", c.docNo())
                        .put("source_file", c.sourceFile())
                        .put("clause_ref", c.clauseRef())
                        .put("text", c.text())
                        .put("duty", v.duty())
                        .put("duty_rule_id", v.dutyRuleId())
                        .put("scope", v.scope())
                        .put("scope_rule_id", v.scopeRuleId())
                        .put("applies_to_repair_order", v.appliesToRepairOrder())
                        .put("deadline_minutes", v.deadlineMinutes())
                        .put("deadline_rule_id", v.deadlineRuleId())
                        .put("signoff_required", v.signoffRequired())
                        .put("reason", v.reason()));
                csv.append(csvEscape(c.docNo())).append(',')
                        .append(csvEscape(c.sourceFile())).append(',')
                        .append(csvEscape(c.clauseRef())).append(',')
                        .append(v.duty()).append(',')
                        .append(v.scope()).append(',')
                        .append(v.appliesToRepairOrder()).append(',')
                        .append(v.deadlineMinutes() == null ? "" : v.deadlineMinutes()).append(',')
                        .append(v.signoffRequired()).append(',')
                        .append(csvEscape(v.reason())).append('\n');
                if (v.isPositive()) {
                    positive++;
                } else {
                    negative++;
                }
            }

            Json.Obj doc = Json.obj()
                    .put("generated_at", java.time.LocalDateTime.now().toString())
                    .put("corpus_dir", corpusDir.toString())
                    .put("rules_version", rules.version())
                    .put("rules_file", rules.source().toString())
                    .put("documents", docs.size())
                    .put("clauses", clauses.size())
                    .put("applies_yes", positive)
                    .put("applies_manual_or_no", negative)
                    .put("items", arr);
            Path jsonFile = outDir.resolve("basis-index.json");
            Files.writeString(jsonFile, doc.toPretty(), StandardCharsets.UTF_8);
            Path csvFile = outDir.resolve("basis-index.csv");
            Files.writeString(csvFile, csv.toString(), StandardCharsets.UTF_8);

            out.println("=== 规范义务索引 ===");
            out.println("语料目录：" + corpusDir);
            out.println("语料份数：" + docs.size() + "（其中降级读取 " + docs.stream().filter(CorpusDoc::degraded).count() + " 份）");
            out.println("切出条款：" + clauses.size());
            out.println("判定为设备维保直接承接（applies=yes）：" + positive + " 条");
            out.println("判定为需人工确认或不承接：" + negative + " 条");
            out.println("产物：" + jsonFile);
            out.println("产物：" + csvFile);
            out.println("工作态库：" + config.workDb());
            out.println("--- 前 5 条判定示例 ---");
            int shown = 0;
            for (Clause c : clauses) {
                Verdict v = judge.judge(c.text(), c.docNo(), c.clauseRef(), c.sourceFile());
                out.println("[" + c.docNo() + " " + c.clauseRef() + "] duty=" + v.duty()
                        + " scope=" + v.scope() + " applies=" + v.appliesToRepairOrder()
                        + " :: " + trim(c.text(), 60));
                if (++shown >= 5) {
                    break;
                }
            }
        }
    }

    // ----------------------------------------------------------------- intake

    private void intake(Map<String, String> opts) throws IOException {
        RuleBook rules = RuleBook.load(config.rulesFile());
        Lexicon lexicon = Lexicon.load(config.dictDir());
        FaultCardExtractor extractor = new FaultCardExtractor(lexicon);
        PriorityJudge priorityJudge = new PriorityJudge(rules);

        Path input = opts.containsKey("input")
                ? Path.of(opts.get("input")).toAbsolutePath().normalize()
                : config.home().resolve("inbox").normalize();
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(input)) {
            try (var s = Files.list(input)) {
                s.filter(p -> p.getFileName().toString().endsWith(".txt"))
                        .sorted()
                        .forEach(files::add);
            }
        } else if (Files.isRegularFile(input)) {
            files.add(input);
        } else {
            throw new AppConfig.ConfigException("找不到报修输入：" + input
                    + "；请把报修投递文件放进 inbox/，或用 --input 指定文件或目录。");
        }
        if (files.isEmpty()) {
            throw new AppConfig.ConfigException("输入目录里没有 .txt 报修文件：" + input
                    + "；投递文件格式见 docs/RUNBOOK.md「输入样例」一节。");
        }

        try (WorkStore store = new WorkStore(config.workDb())) {
            // 规范义务索引为空时先跑一次 basis，保证合规检查项有真实来源
            if (store.applicableChecks().isEmpty()) {
                out.println("[提示] 本地尚无规范义务索引，先执行一次 basis 以回填合规检查项。");
            }
            IntakeService service = new IntakeService(config, rules, extractor, priorityJudge, store);
            List<IntakeService.IntakeResult> results = new ArrayList<>();
            for (Path f : files) {
                results.add(service.handle(IntakeService.parseRequest(f)));
            }

            StringBuilder csv = new StringBuilder();
            csv.append("repair_no,reported_at,device_code,device_name,tier,symptom_code,symptom_text,priority,"
                    + "sla_minutes,state,evidence_quote,basis_doc_no,basis_clause_ref\n");
            for (IntakeService.IntakeResult r : results) {
                String quote = r.card().evidenceSpans().isEmpty() ? ""
                        : r.card().evidenceSpans().get(0).quote();
                csv.append(csvEscape(r.request().repairNo())).append(',')
                        .append(csvEscape(r.request().reportedAt())).append(',')
                        .append(csvEscape(r.card().deviceCandidates().isEmpty() ? ""
                                : r.card().deviceCandidates().get(0).deviceCode())).append(',')
                        .append(csvEscape(r.card().deviceCandidates().isEmpty() ? ""
                                : r.card().deviceCandidates().get(0).deviceName())).append(',')
                        .append(csvEscape(r.card().tier())).append(',')
                        .append(csvEscape(r.card().symptomCode() == null ? "" : r.card().symptomCode())).append(',')
                        .append(csvEscape(r.card().symptomText() == null ? "" : r.card().symptomText())).append(',')
                        .append(r.priority().priority()).append(',')
                        .append(r.priority().slaMinutes() == null ? "" : r.priority().slaMinutes()).append(',')
                        .append(r.state()).append(',')
                        .append(csvEscape(quote)).append(',')
                        .append(csvEscape(r.priority().basisDocNo())).append(',')
                        .append(csvEscape(r.priority().basisClauseRef())).append('\n');
            }
            Path outDir = config.ensureOutDir();
            Path board = outDir.resolve("dispatch-board.csv");
            Files.writeString(board, csv.toString(), StandardCharsets.UTF_8);

            out.println("=== 报修判定 ===");
            out.println("输入：" + input + "（" + files.size() + " 条报修）");
            for (IntakeService.IntakeResult r : results) {
                out.println("--- " + r.request().repairNo() + " ---");
                out.println("原话：" + trim(r.request().rawText(), 60));
                out.println("设备：" + (r.card().deviceCandidates().isEmpty() ? "未识别"
                        : r.card().deviceCandidates().get(0).deviceName() + "（" + r.card().tier() + "）"));
                out.println("现象：" + (r.card().symptomText() == null ? "未命中词表" : r.card().symptomText())
                        + " 置信度：" + r.card().confidence() + "（" + r.card().confidenceSource() + "）");
                out.println("优先级：" + r.priority().priority() + "（" + r.priority().ruleId() + " " + r.priority().ruleLabel() + "）");
                out.println("依据：" + r.priority().basisDocNo() + " " + r.priority().basisClauseRef()
                        + " :: " + trim(r.priority().basisQuote(), 40));
                out.println("合规检查项：" + r.checks().size() + " 条直接承接 / " + r.manualChecks().size() + " 条待人工确认");
                out.println("资产解析：" + r.asset().status() + " —— " + r.asset().detail());
                out.println("状态：" + r.state() + "；下一步：" + r.nextAction());
                out.println("产物：" + r.faultCardFile());
            }
            out.println("产物：" + board);
            out.println("工作态库：" + config.workDb() + " " + store.counts());
        }
    }

    // ------------------------------------------------------------------ slice

    /** 主干纵切：intake 落固定故障卡；dispatch 落逐单派单产物。 */
    private void slice(Map<String, String> opts) throws IOException {
        String which = opts.getOrDefault("slice", "intake");
        SliceService service = new SliceService(config, out);
        switch (which) {
            case "intake" -> {
                intake(opts);
                service.writeFaultCardSnapshot();
            }
            case "dispatch" -> service.dispatch();
            default -> throw new AppConfig.ConfigException("未知纵切：" + which
                    + "；可用 intake / dispatch。");
        }
    }

    // ------------------------------------------------------------------ audit

    /** 三链合一导出：--repair <单号> 或 --batch --from YYYY-MM-DD --to YYYY-MM-DD。 */
    private void audit(Map<String, String> opts) throws IOException {
        try (org.chaosforge.repair.store.Db db = org.chaosforge.repair.store.Db.open(
                config.workDb(), config.home().resolve("migrations/001_init.sql"))) {
            AuditExportService service = new AuditExportService(db, config);
            if (opts.containsKey("batch")) {
                Path file = service.exportBatch(opts.get("from"), opts.get("to"));
                out.println("批次导出：" + file);
                return;
            }
            String repairNo = opts.get("repair");
            if (repairNo == null || repairNo.isBlank()) {
                throw new AppConfig.ConfigException("请指定 --repair <工单号>，或用 --batch --from --to 做批次导出。");
            }
            out.println("全过程记录：" + service.exportRepair(repairNo));
        }
    }

    // ----------------------------------------------------------------- doctor

    private void doctor() {
        out.println("=== 自检（doctor）===");
        boolean ok = true;
        out.println("[1] 配置");
        for (Map.Entry<String, String> e : config.describe().entrySet()) {
            out.println("    " + e.getKey() + " = " + e.getValue());
        }
        if (!config.has(AppConfig.EQUIPMENT_BASE_URL)) {
            out.println("    ! 未配置 EQUIPMENT_BASE_URL：资产台账不会被调用，报修的资产只做词表识别并显式标注「资产未校验」。");
        }
        if (!config.has(AppConfig.EQUIPMENT_TOKEN)) {
            out.println("    ! 未配置 EQUIPMENT_TOKEN：调用台账时不会带 Bearer 头（台账会拒绝）。");
        }

        out.println("[2] 规则表");
        try {
            RuleBook rules = RuleBook.load(config.rulesFile());
            out.println("    OK " + rules.source() + "（version " + rules.version()
                    + "，义务规则 " + rules.dutyRules().size() + " 条，优先级规则 " + rules.priorityRules().size() + " 条）");
        } catch (Exception e) {
            ok = false;
            out.println("    ! 规则表不可用：" + e.getMessage());
        }

        out.println("[3] 设备词表");
        try {
            Lexicon lex = Lexicon.load(config.dictDir());
            out.println("    OK 设备 " + lex.devices().size() + " 类 / 现象 " + lex.symptoms().size()
                    + " 条 / 部件 " + lex.components().size() + " 条（" + config.dictDir() + "）");
        } catch (Exception e) {
            ok = false;
            out.println("    ! 词表不可用：" + e.getMessage());
        }

        out.println("[4] 院内语料");
        Path corpus = config.corpusDir();
        if (!Files.isDirectory(corpus)) {
            ok = false;
            out.println("    ! 语料目录不存在：" + corpus + "；请在仓库 round 目录下执行，或设置 CORPUS_DIR。");
        } else {
            CorpusReader reader = new CorpusReader(corpus);
            CorpusReader.CorpusStats stats = reader.stats();
            out.println("    OK " + corpus + "：元数据 " + stats.total() + " 份，正文可读 " + stats.readable()
                    + " 份（降级 " + stats.degraded() + " 份），无正文 " + stats.skipped() + " 份");
        }

        out.println("[5] 产物目录与工作态库");
        try {
            Path dir = config.ensureOutDir();
            Path probe = dir.resolve(".doctor-write-probe");
            Files.writeString(probe, "ok");
            Files.deleteIfExists(probe);
            out.println("    OK 产物目录可写：" + dir);
        } catch (Exception e) {
            ok = false;
            out.println("    ! 产物目录不可写：" + e.getMessage());
        }
        try (WorkStore store = new WorkStore(config.workDb())) {
            out.println("    OK 工作态库：" + config.workDb() + " " + store.counts());
        } catch (Exception e) {
            ok = false;
            out.println("    ! 工作态库不可用：" + e.getMessage());
        }

        out.println(ok ? "自检通过。" : "自检未通过：请按上面的 ! 提示逐条修复。");
    }

    // ------------------------------------------------------------------ 工具

    private static Map<String, String> parseOptions(String[] args, int from) {
        Map<String, String> opts = new LinkedHashMap<>();
        for (int i = from; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) {
                continue;
            }
            String key = a.substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                opts.put(key, args[++i]);
            } else {
                opts.put(key, "true");
            }
        }
        return opts;
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        String one = s.replace('\n', ' ').trim();
        return one.length() <= max ? one : one.substring(0, max) + "…";
    }

    private static String csvEscape(String s) {
        if (s == null) {
            return "";
        }
        String v = s.replace("\"", "\"\"").replace("\n", " ").replace("\r", " ");
        return v.contains(",") ? "\"" + v + "\"" : v;
    }

    private static void usage(PrintStream out) {
        out.println("""
                医疗设备报修调度系统 · 命令行入口

                用法：
                  java -jar target/equipment-repair-dispatch.jar <子命令> [选项]

                子命令：
                  basis     读院内真实语料（domain/corpus）→ 逐条判定规范义务 → 落 out/basis-index.json 与 out/basis-index.csv
                  intake    读报修原话（默认 inbox/）→ 故障卡 + 优先级 + 依据 → 落 out/fault-card-*.json 与 out/dispatch-board.csv
                  slice     主干纵切：--slice intake 另落 out/fault-card.json；--slice dispatch 落 out/repair-order-<repair_no>.json
                  audit     三链合一导出：--repair <单号> 或 --batch --from <日期> --to <日期>
                  doctor    自检：配置 / 规则表 / 词表 / 语料 / 产物目录与工作态库
                  help      显示本帮助

                常用选项：
                  --input <文件或目录>   intake 的输入（默认 inbox/）
                  --out <目录>           产物目录（默认 out/）

                环境变量（凭据一律从环境变量读）：
                  EQUIPMENT_BASE_URL / EQUIPMENT_TOKEN   院内资产台账（读资产）
                  MODEL_BASE_URL / MODEL_API_KEY / MODEL_NAME / MODEL_TIMEOUT_MS   模型服务（OpenAI-compatible）
                  WECOM_WEBHOOK_URL                      企业微信机器人（催办 / 升级）
                  CORPUS_DIR / WORK_DB / OUT_DIR / RULES_FILE / DICT_DIR   路径覆盖

                完整说明见 docs/RUNBOOK.md。""");
    }
}
