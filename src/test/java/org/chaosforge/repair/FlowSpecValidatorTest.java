package org.chaosforge.repair;

import org.chaosforge.repair.flowspec.FlowSpec;
import org.chaosforge.repair.flowspec.FlowSpecValidator;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=14：规格校验器的四类错误各能被捕获并报出字段路径。 */
class FlowSpecValidatorTest {

    private final FlowSpecValidator validator = new FlowSpecValidator();

    @Test
    void danglingRouteAndOrphanAreReportedWithFieldPath() {
        FlowSpec spec = spec(
                new FlowSpec.Node("a", "A", "human", 10, null, null, "missing"),
                new FlowSpec.Node("orphan", "孤立", "human", 10, null, null, null));
        List<String> errors = validator.validate(spec, Set.of(), Set.of());
        assertTrue(errors.stream().anyMatch(e -> e.contains("nodes.a.next")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("孤儿")), errors.toString());
    }

    @Test
    void missingDecisionKeyConnectorAndIllegalTimeoutAreReported() {
        FlowSpec spec = spec(new FlowSpec.Node("a", "A", "service", 0, "absent", "absent", null));
        List<String> errors = validator.validate(spec, Set.of("priority"), Set.of("ledgerWrite"));
        assertTrue(errors.stream().anyMatch(e -> e.contains("nodes.a.decisionKey")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("nodes.a.connector")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("nodes.a.timeoutMinutes")), errors.toString());
    }

    @Test
    void emptyNodeTableAndDuplicateKeysAreRejected() {
        assertTrue(validator.validate(spec(), Set.of(), Set.of()).stream()
                .anyMatch(e -> e.contains("nodes：节点表为空")));
        FlowSpec duplicate = new FlowSpec("x", LocalDate.now(), null, Set.of(), Set.of(),
                Map.of("a", new FlowSpec.Node("a", "A", "human", 10, null, null, null)),
                List.of("a", "a"));
        assertTrue(validator.validate(duplicate, Set.of(), Set.of()).stream()
                .anyMatch(e -> e.contains("重复 nodeKey")));
    }

    private static FlowSpec spec(FlowSpec.Node... nodes) {
        Map<String, FlowSpec.Node> map = new java.util.LinkedHashMap<>();
        for (FlowSpec.Node n : nodes) {
            map.put(n.key(), n);
        }
        List<String> order = List.of(map.keySet().toArray(new String[0]));
        return new FlowSpec("test", LocalDate.now(), null, Set.of(), Set.of(), map, order);
    }
}
