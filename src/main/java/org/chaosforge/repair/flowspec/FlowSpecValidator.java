package org.chaosforge.repair.flowspec;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 规格校验器：一次返回全部错误，每条带 YAML 字段路径。 */
public final class FlowSpecValidator {

    public List<String> validate(FlowSpec spec, Set<String> knownDecisionKeys, Set<String> knownConnectors) {
        List<String> errors = new ArrayList<>();
        if (spec.version() == null || spec.version().isBlank()) {
            errors.add("version：版本号缺失");
        }
        if (spec.nodes().isEmpty()) {
            errors.add("nodes：节点表为空");
            return errors;
        }
        LinkedHashSet<String> reachable = new LinkedHashSet<>();
        String cursor = spec.order().isEmpty() ? null : spec.order().get(0);
        while (cursor != null && !cursor.isBlank() && reachable.add(cursor)) {
            FlowSpec.Node node = spec.nodes().get(cursor);
            if (node == null) {
                errors.add("nodes." + cursor + ".next：路由目标不存在 " + cursor);
                break;
            }
            cursor = node.next();
        }
        for (FlowSpec.Node node : spec.nodes().values()) {
            String base = "nodes." + node.key();
            if (!reachable.contains(node.key())) {
                errors.add(base + "：孤儿节点，从首节点不可达");
            }
            if (!Set.of("human", "service", "timer").contains(node.type())) {
                errors.add(base + ".type：非法节点类型 " + node.type());
            }
            if (node.timeoutMinutes() < 0) {
                errors.add(base + ".timeoutMinutes：时限必须为正数或 0（终节点）");
            }
            if (!"closed".equals(node.key()) && node.timeoutMinutes() == 0) {
                errors.add(base + ".timeoutMinutes：非终节点时限必须为正数");
            }
            if (node.next() != null && !spec.nodes().containsKey(node.next())) {
                errors.add(base + ".next：路由目标不存在 " + node.next());
            }
            if (node.decisionKey() != null && !knownDecisionKeys.contains(node.decisionKey())) {
                errors.add(base + ".decisionKey：决策键未在 decisions.yaml 中定义 " + node.decisionKey());
            }
            if (node.connector() != null && !knownConnectors.contains(node.connector())) {
                errors.add(base + ".connector：连接器绑定不可解析 " + node.connector());
            }
        }
        boolean hasTerminal = spec.nodes().values().stream().anyMatch(n -> n.next() == null);
        if (!hasTerminal) {
            errors.add("nodes：无死路校验失败，全部节点都有下一节点");
        }
        if (new HashSet<>(spec.order()).size() != spec.order().size()) {
            errors.add("nodes：存在重复 nodeKey");
        }
        return errors;
    }
}
