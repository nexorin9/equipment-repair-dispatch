package org.chaosforge.repair.store;

import java.nio.file.Path;
import java.sql.Connection;

/** 工作态数据库聚合入口：持有连接并暴露全部 repository（权威源仍是资产台账）。 */
public final class Db implements AutoCloseable {

    public final RepairOrderRepository orders;
    public final ProcessInstanceRepository processes;
    public final ActivityInstanceRepository activities;
    public final IncidentRepository incidents;
    public final NodeEventRepository events;
    public final OutboundCallRepository outbound;
    public final ModelCallRepository modelCalls;
    public final PendingWritebackRepository pending;
    public final DecisionSnapshotRepository decisions;
    public final JobRunRepository jobs;

    private final Connection conn;

    public Db(Connection conn) {
        this.conn = conn;
        this.orders = new RepairOrderRepository(conn);
        this.processes = new ProcessInstanceRepository(conn);
        this.activities = new ActivityInstanceRepository(conn);
        this.incidents = new IncidentRepository(conn);
        this.events = new NodeEventRepository(conn);
        this.outbound = new OutboundCallRepository(conn);
        this.modelCalls = new ModelCallRepository(conn);
        this.pending = new PendingWritebackRepository(conn);
        this.decisions = new DecisionSnapshotRepository(conn);
        this.jobs = new JobRunRepository(conn);
    }

    public static Db open(Path dbFile, Path migrationSql) {
        Migrator migrator = Migrator.open(dbFile);
        try {
            migrator.migrate(migrationSql);
            return new Db(migrator.connection());
        } catch (RuntimeException e) {
            try {
                migrator.connection().close();
            } catch (Exception ignored) {
                // 迁移已失败，关闭失败不覆盖原始异常
            }
            throw e;
        }
    }

    public Connection connection() {
        return conn;
    }

    @Override
    public void close() {
        try {
            conn.close();
        } catch (Exception ignored) {
            // 关闭失败不影响已完成写入
        }
    }
}
