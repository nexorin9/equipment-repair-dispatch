package org.chaosforge.repair;

import org.chaosforge.repair.store.Db;

import java.nio.file.Path;

/** 测试用工作态库：每个用例一个临时 SQLite 文件，跑同一份迁移脚本。 */
public final class TestDb {
    private TestDb() {
    }

    public static Db open(Path tempDir) {
        return Db.open(tempDir.resolve("test.db"), Path.of("migrations/001_init.sql"));
    }
}
