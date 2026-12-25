package org.chaosforge.repair;

import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

class MigrationTest {

    @TempDir
    Path temp;

    @Test
    void emptyDbCanMigrateAndRepeatIsIdempotent() {
        Path file = temp.resolve("fresh.db");
        try (Db db = Db.open(file, Path.of("migrations/001_init.sql"))) {
            db.orders.count();
            db.processes.findByBusinessKey("REQ-NONE");
        }
        try (Db db = Db.open(file, Path.of("migrations/001_init.sql"))) {
            assertEquals(0, db.orders.count());
        }
    }

    @Test
    void incompatibleSchemaFailsExplicitly() throws Exception {
        Path file = temp.resolve("broken.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement st = c.createStatement()) {
            st.executeUpdate("CREATE TABLE repair_orders(repair_no TEXT PRIMARY KEY)");
        }
        assertThrows(IllegalStateException.class,
                () -> Db.open(file, Path.of("migrations/001_init.sql")));
    }
}
