package org.chaosforge.repair.decision;

import org.chaosforge.repair.domain.DecisionResult;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.store.Db;
import org.chaosforge.repair.store.DecisionSnapshotRepository;
import org.yaml.snakeyaml.Yaml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 按 key 取决策表，逐条规则求值，首条命中即返回。规则顺序敏感（特殊 → 一般）。
 * 模型输出只作为输入变量之一，不直接决定结论。
 */
public final class DecisionTable {

    public record Rule(String id, String expression, Object conclusion, String label) {
    }

    public record Table(String key, String description, List<Rule> rules) {
    }

    private final Map<String, Table> tables;
    private final Db db;

    public DecisionTable(Path yamlFile, Db db) {
        this(load(yamlFile), db);
    }

    public DecisionTable(Map<String, Table> tables, Db db) {
        this.tables = tables;
        this.db = db;
    }

    public static Map<String, Table> load(Path file) {
        try {
            Object loaded = new Yaml().load(Files.newInputStream(file));
            Map<String, Object> root = (Map<String, Object>) loaded;
            Map<String, Object> rawTables = (Map<String, Object>) root.get("tables");
            Map<String, Table> out = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : rawTables.entrySet()) {
                Map<String, Object> table = (Map<String, Object>) e.getValue();
                List<Rule> rules = new ArrayList<>();
                if (table.get("rules") instanceof List<?> list) {
                    for (Object item : list) {
                        Map<String, Object> r = (Map<String, Object>) item;
                        rules.add(new Rule(String.valueOf(r.get("id")), String.valueOf(r.get("when")),
                                r.get("then"), String.valueOf(r.getOrDefault("label", ""))));
                    }
                }
                out.put(e.getKey(), new Table(e.getKey(), String.valueOf(table.getOrDefault("description", "")), rules));
            }
            return out;
        } catch (Exception ex) {
            throw new IllegalStateException("读决策表失败 " + file + "：" + ex.getMessage(), ex);
        }
    }

    /** 求值；输入缺失 → UNKNOWN，类型不匹配 → TYPE_ERROR，空表 → NO_CONCLUSION。 */
    public DecisionResult evaluate(String key, Map<String, Object> variables, String repairNo) {
        Table table = tables.get(key);
        if (table == null || table.rules().isEmpty()) {
            DecisionResult result = new DecisionResult(key, DecisionResult.Status.NO_CONCLUSION, null, null,
                    null, List.of(), "决策表不存在或为空：" + key
                            + "；不默认落到 p4 之类隐含结果");
            snapshot(repairNo, result, variables);
            return result;
        }
        List<DecisionResult.RuleTrace> chain = new ArrayList<>();
        List<String> misses = new ArrayList<>();
        for (Rule rule : table.rules()) {
            try {
                Dsl.Eval eval = Dsl.evaluate(rule.expression(), variables);
                String detail = eval.detail();
                switch (eval.outcome()) {
                    case TRUE -> {
                        chain.add(new DecisionResult.RuleTrace(rule.id(), true, detail, varsDetail(variables)));
                        DecisionResult result = new DecisionResult(key, DecisionResult.Status.MATCHED,
                                rule.conclusion(), rule.id(), rule.label(), chain, "首条命中：" + rule.id());
                        snapshot(repairNo, result, variables);
                        return result;
                    }
                    case FALSE -> {
                        chain.add(new DecisionResult.RuleTrace(rule.id(), false, "条件不满足 :: " + detail,
                                varsDetail(variables)));
                        misses.add("条件不满足 " + rule.id());
                    }
                    case UNKNOWN -> {
                        chain.add(new DecisionResult.RuleTrace(rule.id(), false, "变量缺失 :: " + detail,
                                varsDetail(variables)));
                        misses.add("变量缺失 " + rule.id());
                    }
                }
            } catch (Dsl.DslTypeException e) {
                chain.add(new DecisionResult.RuleTrace(rule.id(), false, "规则类型不匹配 :: " + e.getMessage(),
                        varsDetail(variables)));
                misses.add("类型不匹配 " + rule.id());
            } catch (Dsl.DslException e) {
                chain.add(new DecisionResult.RuleTrace(rule.id(), false, "语法错误 :: " + e.getMessage(),
                        varsDetail(variables)));
                misses.add("语法错误 " + rule.id());
            }
        }
        boolean unknown = misses.stream().anyMatch(m -> m.startsWith("变量缺失"));
        boolean typeError = misses.stream().anyMatch(m -> m.startsWith("类型不匹配"));
        DecisionResult.Status status = typeError ? DecisionResult.Status.TYPE_ERROR
                : unknown ? DecisionResult.Status.UNKNOWN : DecisionResult.Status.NO_CONCLUSION;
        String reason = "无结论（" + status + "）：" + String.join("；", misses)
                + "；表内无覆盖该输入的规则，不默认落到隐含结果";
        DecisionResult result = new DecisionResult(key, status, null, null, null, chain, reason);
        snapshot(repairNo, result, variables);
        return result;
    }

    public DecisionResult evaluate(String key, Map<String, Object> variables) {
        return evaluate(key, variables, null);
    }

    /** 同输入回放：复算并与快照结论比对。 */
    public boolean replay(String snapshotId, Map<String, Object> variables) {
        if (db == null) {
            throw new IllegalStateException("回放需要数据库以读取快照");
        }
        DecisionSnapshotRepository.Snapshot snapshot = db.decisions.listAll().stream()
                .filter(s -> s.id().equals(snapshotId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("快照不存在：" + snapshotId));
        DecisionResult recomputed = evaluate(snapshot.decisionKey(), variables, null);
        return String.valueOf(recomputed.conclusion()).equals(String.valueOf(
                JsonParserValue(snapshot.resultJson())));
    }

    private static Object JsonParserValue(String json) {
        Map<String, Object> map = org.chaosforge.repair.json.JsonParser.object(json);
        return map.get("conclusion");
    }

    private void snapshot(String repairNo, DecisionResult result, Map<String, Object> variables) {
        if (db == null || repairNo == null) {
            return;
        }
        Json.Obj inputs = Json.obj();
        variables.forEach(inputs::put);
        Json.Arr chain = Json.arr();
        result.chain().forEach(t -> chain.add(Json.obj()
                .put("rule_id", t.ruleId())
                .put("matched", t.matched())
                .put("detail", t.detail())
                .put("variables", t.variables())));
        Json.Obj output = Json.obj()
                .put("decision_key", result.decisionKey())
                .put("status", result.status().name())
                .put("conclusion", result.conclusion())
                .put("rule_id", result.ruleId())
                .put("reason", result.reason());
        db.decisions.save(UUID.randomUUID().toString(), repairNo, result.decisionKey(),
                inputs.toString(), chain.toString(), output.toString());
    }

    private static String varsDetail(Map<String, Object> variables) {
        Json.Obj o = Json.obj();
        variables.forEach((k, v) -> o.put(k, String.valueOf(v)));
        return o.toString();
    }
}
