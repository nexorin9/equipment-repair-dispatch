package org.chaosforge.repair.model;

import java.util.Map;

/** 唯一模型出口：业务层不 import 厂商 SDK，三类结构化调用共用一个边界。 */
public interface ModelGateway {

    enum CallType { EXTRACT, TIMEOUT_REASON, RETURN_ADVICE }

    enum Status { OK, DEGRADED, AUTH_ERROR, UNCONFIGURED }

    record Error(String kind, String message) {
    }

    record Request(CallType type, String repairNo, String rawText, Map<String, Object> variables,
                   Map<String, Object> schema) {
    }

    record Outcome(Status status, Map<String, Object> data, Error error, int attempts, String requestId) {
        public boolean ok() {
            return status == Status.OK;
        }
    }

    boolean configured();

    Outcome call(Request request);
}
