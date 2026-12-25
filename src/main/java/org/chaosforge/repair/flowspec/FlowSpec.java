package org.chaosforge.repair.flowspec;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 版本化流程规格：版本 + 生效期 + 节点/路由/时限/决策键/连接器绑定。 */
public record FlowSpec(
        String version,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        Set<String> decisionKeys,
        Set<String> connectors,
        Map<String, Node> nodes,
        List<String> order) {

    public record Node(String key, String name, String type, int timeoutMinutes,
                       String decisionKey, String connector, String next) {
    }

    public Node first() {
        return nodes.get(order.isEmpty() ? null : order.get(0));
    }

    public boolean effectiveOn(LocalDate date) {
        return (effectiveFrom == null || !date.isBefore(effectiveFrom))
                && (effectiveTo == null || !date.isAfter(effectiveTo));
    }
}
