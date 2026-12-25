package org.chaosforge.repair.config;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 规则表：读 config/rules.yaml。
 *
 * <p>判定条件一律来自规则文件，代码不内置关键词；每条 duty / scope / priority 规则都可带 basis
 * （文号 + 语料文件 + 条款号 + 原文引用），供产物回链到真实规范。
 */
public final class RuleBook {

    /** 带依据的一条规则。value 为规则取值：义务类型（signoff…）或适用范畴（equipment…）。 */
    public record PatternRule(String id, String value, String label, String tier, List<Pattern> patterns,
                               Map<String, Object> basis) {
        public boolean matches(String text) {
            for (Pattern p : patterns) {
                if (p.matcher(text).find()) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 时限规则：命中后按 multiplier 折算成分钟。 */
    public record DeadlineRule(String id, Pattern pattern, int multiplier, String unit) {
    }

    /** 优先级规则。 */
    public record PriorityRule(String id, int order, String priority, String label, Map<String, Object> match,
                                Long slaMinutes, String slaSource, Map<String, Object> basis) {
        @SuppressWarnings("unchecked")
        public List<String> tiers() {
            Object t = match.get("tiers");
            return t instanceof List<?> l ? (List<String>) l : List.of();
        }

        @SuppressWarnings("unchecked")
        public List<String> symptoms() {
            Object s = match.get("symptoms");
            return s instanceof List<?> l ? (List<String>) l : List.of();
        }
    }

    /** 合规检查项要求：义务类型 → 派单后必须满足的动作。 */
    public record ComplianceRule(String duty, String requirement) {
    }

    private final String version;
    private final List<Pattern> modalPatterns;
    private final List<PatternRule> dutyRules;
    private final List<PatternRule> scopeRules;
    private final List<DeadlineRule> deadlineRules;
    private final List<Pattern> signoffPatterns;
    private final Map<String, String> appliesMap;
    private final List<PriorityRule> priorityRules;
    private final List<ComplianceRule> complianceRules;
    private final Path source;

    private RuleBook(Path source, String version, List<Pattern> modalPatterns, List<PatternRule> dutyRules,
                     List<PatternRule> scopeRules, List<DeadlineRule> deadlineRules, List<Pattern> signoffPatterns,
                     Map<String, String> appliesMap, List<PriorityRule> priorityRules,
                     List<ComplianceRule> complianceRules) {
        this.source = source;
        this.version = version;
        this.modalPatterns = modalPatterns;
        this.dutyRules = dutyRules;
        this.scopeRules = scopeRules;
        this.deadlineRules = deadlineRules;
        this.signoffPatterns = signoffPatterns;
        this.appliesMap = appliesMap;
        this.priorityRules = priorityRules;
        this.complianceRules = complianceRules;
    }

    @SuppressWarnings("unchecked")
    public static RuleBook load(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new AppConfig.ConfigException("找不到规则表 " + file
                    + "；请在项目根目录执行，或用 RULES_FILE 指定规则表路径。");
        }
        Map<String, Object> root;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            root = new Yaml().load(r);
        } catch (IOException e) {
            throw new AppConfig.ConfigException("读取规则表失败 " + file + "：" + e.getMessage());
        }
        if (root == null) {
            throw new AppConfig.ConfigException("规则表为空 " + file);
        }

        List<Pattern> modal = patternsOf(root.get("modal"));
        List<PatternRule> duty = new ArrayList<>();
        for (Map<String, Object> m : listOf(root.get("duty_rules"))) {
            duty.add(new PatternRule(str(m.get("id")), str(m.get("duty")), str(m.get("label")), "",
                    patternsOf(m.get("patterns")), mapOf(m.get("basis"))));
        }
        // 规则表里的 duty_rules 已按 order 升序书写；此处不再重排，保证「先命中者为准」与文件一致。

        List<PatternRule> scope = new ArrayList<>();
        for (Map<String, Object> m : listOf(root.get("scope_rules"))) {
            scope.add(new PatternRule(str(m.get("scope")), str(m.get("scope")), str(m.get("label")),
                    str(m.get("tier")), patternsOf(m.get("patterns")), Map.of()));
        }

        List<DeadlineRule> deadlines = new ArrayList<>();
        for (Map<String, Object> m : listOf(root.get("deadline_rules"))) {
            deadlines.add(new DeadlineRule(str(m.get("id")),
                    Pattern.compile(str(m.get("pattern"))),
                    (int) num(m.get("multiplier")), str(m.get("unit"))));
        }

        Map<String, String> applies = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : mapOf(root.get("applies_map")).entrySet()) {
            applies.put(e.getKey(), str(e.getValue()));
        }

        List<PriorityRule> priorities = new ArrayList<>();
        for (Map<String, Object> m : listOf(root.get("priority_rules"))) {
            priorities.add(new PriorityRule(str(m.get("id")), (int) num(m.get("order")), str(m.get("priority")),
                    str(m.get("label")), mapOf(m.get("match")),
                    m.get("sla_minutes") == null ? null : (long) num(m.get("sla_minutes")),
                    str(m.get("sla_source")), mapOf(m.get("basis"))));
        }
        priorities.sort((a, b) -> Integer.compare(a.order(), b.order()));

        List<ComplianceRule> compliance = new ArrayList<>();
        for (Map<String, Object> m : listOf(root.get("compliance_duty_map"))) {
            compliance.add(new ComplianceRule(str(m.get("duty")), str(m.get("requirement"))));
        }

        return new RuleBook(file, str(root.get("version")), modal, duty, scope, deadlines,
                patternsOf(((Map<String, Object>) root.getOrDefault("signoff", Map.of())).get("patterns")),
                applies, priorities, compliance);
    }

    @SuppressWarnings("unchecked")
    private static List<Pattern> patternsOf(Object node) {
        List<Pattern> out = new ArrayList<>();
        if (node instanceof Map<?, ?> map) {
            node = map.get("patterns");
        }
        if (node instanceof List<?> l) {
            for (Object o : l) {
                if (o != null) {
                    out.add(Pattern.compile(str(o)));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Object node) {
        if (node instanceof List<?> l) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) {
                    out.add((Map<String, Object>) m);
                }
            }
            return out;
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object node) {
        return node instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static double num(Object o) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(str(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public String version() {
        return version;
    }

    public Path source() {
        return source;
    }

    public List<Pattern> modalPatterns() {
        return modalPatterns;
    }

    public List<PatternRule> dutyRules() {
        return dutyRules;
    }

    public List<PatternRule> scopeRules() {
        return scopeRules;
    }

    public List<DeadlineRule> deadlineRules() {
        return deadlineRules;
    }

    public List<Pattern> signoffPatterns() {
        return signoffPatterns;
    }

    public String appliesFor(String scope) {
        return appliesMap.getOrDefault(scope, "manual");
    }

    public List<PriorityRule> priorityRules() {
        return priorityRules;
    }

    public ComplianceRule complianceFor(String duty) {
        return complianceRules.stream().filter(c -> c.duty().equals(duty)).findFirst().orElse(null);
    }
}
