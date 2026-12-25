package org.chaosforge.repair.domain;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;

/** 活动实例：人工节点的 waitingSince 是超时判定的唯一时间基准。 */
public record ActivityInstance(
        String activityInstanceId,
        String processInstanceId,
        String parentActivityInstanceId,
        String nodeKey,
        String nodeName,
        String nodeState,
        String waitingUser,
        String waitingSince,
        String closedAt,
        String createdAt) {

    public long waitedMinutes(LocalDateTime now) {
        if (waitingSince == null || waitingSince.isBlank()) {
            return 0;
        }
        try {
            return Duration.between(LocalDateTime.parse(waitingSince), now).toMinutes();
        } catch (DateTimeParseException e) {
            return 0;
        }
    }
}
