package org.chaosforge.repair;

import org.chaosforge.repair.domain.ProcessInstance;
import org.chaosforge.repair.flowspec.FlowSpecRegistry;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=14：好配置切换生效版本，坏配置保留旧版本，在途实例版本不变。 */
class HotReloadTest {

    @TempDir
    Path temp;

    @Test
    void goodConfigSwitchesBadConfigKeepsOldAndInFlightVersionIsFrozen() throws Exception {
        try (Db db = TestDb.open(temp)) {
            Path spec = temp.resolve("flow.yaml");
            Path decisions = temp.resolve("decisions.yaml");
            String base = Files.readString(Path.of("config/repair-flow.yaml"));
            Files.writeString(spec, base);
            Files.writeString(decisions, Files.readString(Path.of("config/decisions.yaml")));
            FlowSpecRegistry registry = new FlowSpecRegistry(spec, decisions, db);
            assertEquals("1.0.0", registry.load().version());
            db.processes.save(ProcessInstance.create("PI-HOT", "repair-flow", "REQ-HOT001", "1.0.0", Map.of()));

            Files.writeString(spec, base.replace("version: 1.0.0", "version: 2.0.0"));
            assertTrue(registry.reloadIfChanged());
            assertEquals("2.0.0", registry.currentVersion());
            assertEquals("1.0.0", db.processes.findByBusinessKey("REQ-HOT001").specVersion());

            Files.writeString(spec, base.replace("version: 2.0.0", "version: 3.0.0")
                    .replace("next: accepted", "next: ghost"));
            assertFalse(registry.reloadIfChanged());
            assertEquals("2.0.0", registry.currentVersion());
            assertEquals("1.0.0", db.processes.findByBusinessKey("REQ-HOT001").specVersion());
        }
    }
}
