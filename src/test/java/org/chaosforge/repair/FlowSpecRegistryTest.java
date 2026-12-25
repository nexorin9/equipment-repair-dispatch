package org.chaosforge.repair;

import org.chaosforge.repair.flowspec.FlowSpec;
import org.chaosforge.repair.flowspec.FlowSpecRegistry;
import org.chaosforge.repair.flowspec.FlowSpecValidator;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FlowSpecRegistryTest {

    @TempDir
    Path temp;

    @Test
    void loadRegistersVersionAndSelectsEffectiveVersion() throws Exception {
        try (Db db = TestDb.open(temp)) {
            Path spec = temp.resolve("flow.yaml");
            Path decisions = temp.resolve("decisions.yaml");
            write(spec, Files.readString(Path.of("config/repair-flow.yaml")));
            write(decisions, Files.readString(Path.of("config/decisions.yaml")));
            FlowSpecRegistry registry = new FlowSpecRegistry(spec, decisions, db);
            FlowSpec current = registry.load();
            assertEquals("1.0.0", current.version());
            assertEquals("1.0.0", registry.currentVersion());
            assertSame(current, registry.effectiveOn(LocalDate.of(2026, 6, 1)));
            assertEquals(1, registeredVersions(db));
        }
    }

    @Test
    void badConfigKeepsOldVersionAndDoesNotRewriteInFlightInstance() throws Exception {
        try (Db db = TestDb.open(temp)) {
            Path spec = temp.resolve("flow.yaml");
            Path decisions = temp.resolve("decisions.yaml");
            write(spec, Files.readString(Path.of("config/repair-flow.yaml")));
            write(decisions, Files.readString(Path.of("config/decisions.yaml")));
            FlowSpecRegistry registry = new FlowSpecRegistry(spec, decisions, db);
            registry.load();
            db.processes.save(org.chaosforge.repair.domain.ProcessInstance.create(
                    "PI-FIXED", "repair-flow", "REQ-SPEC001", registry.currentVersion(), java.util.Map.of()));
            assertEquals("1.0.0", db.processes.findByBusinessKey("REQ-SPEC001").specVersion());

            write(spec, Files.readString(Path.of("config/repair-flow.yaml"))
                    .replace("next: accepted", "next: no_such_node"));
            assertFalse(registry.reloadIfChanged());
            assertEquals("1.0.0", registry.currentVersion());
            assertEquals("1.0.0", db.processes.findByBusinessKey("REQ-SPEC001").specVersion());
        }
    }

    @Test
    void validatorCatchesFourErrorClasses() {
        FlowSpecRegistry registry = new FlowSpecRegistry(temp.resolve("none.yaml"), temp.resolve("none2.yaml"), null);
        FlowSpec bad = new FlowSpec("bad", LocalDate.now(), null, Set.of("priority"), Set.of("conn-a"),
                java.util.Map.of(
                        "a", new FlowSpec.Node("a", "A", "human", 10, "missing_key", "conn-b", "nowhere"),
                        "orphan", new FlowSpec.Node("orphan", "孤立", "human", 0, null, null, null)),
                java.util.List.of("a", "orphan"));
        var errors = new FlowSpecValidator().validate(bad, Set.of("priority"), Set.of("conn-a"));
        assertTrue(errors.stream().anyMatch(e -> e.contains("next")), "悬空路由");
        assertTrue(errors.stream().anyMatch(e -> e.contains("decisionKey")), "缺决策键");
        assertTrue(errors.stream().anyMatch(e -> e.contains("connector")), "连接器不可解析");
        assertTrue(errors.stream().anyMatch(e -> e.contains("孤儿")), "孤儿节点");
        assertNotNull(registry);
    }

    private static int registeredVersions(Db db) {
        try (var st = db.connection().createStatement();
             var rs = st.executeQuery("SELECT COUNT(*) FROM spec_versions")) {
            rs.next();
            return rs.getInt(1);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(Path path, String content) {
        try {
            Files.writeString(path, content);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
