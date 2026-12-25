package org.chaosforge.repair.connector;

import org.chaosforge.repair.store.Db;
import org.chaosforge.repair.store.PendingWritebackRepository;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

/** 待补写队列：失败请求保留幂等键与下次重试时间，重投不产生重复工单。 */
public final class WritebackQueue {

    private final Db db;

    public WritebackQueue(Db db) {
        this.db = db;
    }

    public boolean enqueue(String repairNo, OutboundConnector.Request request, String reason, int attempts) {
        if (db.pending.findPending(repairNo, request.idempotencyKey()) != null) {
            // 同一幂等键已有在途待补写：重投只复用原条目，不新增第二张工单或第二条待办。
            db.events.append(repairNo, "writeback", "system", "WRITEBACK_DEDUPLICATED",
                    "幂等键 " + request.idempotencyKey() + " 已在待补写队列，跳过重复入队");
            return false;
        }
        db.pending.enqueue(new PendingWritebackRepository.Item(
                "Q-" + UUID.randomUUID().toString().substring(0, 12), repairNo,
                request.url(), request.method(), request.body(), request.idempotencyKey(),
                reason, attempts, nextRetry(attempts).toString(), "PENDING",
                LocalDateTime.now().toString(), null));
        db.events.append(repairNo, "writeback", "system", "WRITEBACK_QUEUED",
                reason + "；下次重试 " + nextRetry(attempts));
        return true;
    }

    public List<PendingWritebackRepository.Item> due() {
        return db.pending.listDue();
    }

    /** 人工重投或定时重投：复用原幂等键；成功标 synced 并留痕。 */
    public boolean replay(PendingWritebackRepository.Item item, OutboundConnector connector) {
        OutboundConnector.Request request = new OutboundConnector.Request(
                "ledgerWrite", item.endpoint(), item.method(),
                java.util.Map.of("Content-Type", "application/json"),
                item.requestJson(), item.repairNo(), item.idempotencyKey());
        OutboundConnector.Response response = connector.execute(request);
        if (response.ok()) {
            db.pending.markSynced(item.queueId());
            db.events.append(item.repairNo(), "writeback", "operator", "WRITEBACK_REPLAYED",
                    "回执 " + response.body() + "；幂等键 " + item.idempotencyKey());
            return true;
        }
        enqueue(item.repairNo(), request, response.reason(), item.attempts() + 1);
        return false;
    }

    public static LocalDateTime nextRetry(int attempts) {
        long delay = Math.min(60, 5L << Math.max(0, attempts - 1));
        return LocalDateTime.now().plusMinutes(delay);
    }

    public static boolean isDue(String nextRetryAt) {
        try {
            return !LocalDateTime.now().isBefore(LocalDateTime.parse(nextRetryAt));
        } catch (DateTimeParseException e) {
            return false;
        }
    }
}
