package org.chaosforge.repair.jobs;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.HttpOutboundConnector;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.OutboundConnector;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.store.Db;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** 企业微信机器人出站：凭据只从环境变量读；失败建 incident 并在节点事件可见。 */
public final class WebhookNotifier {

    private final String url;
    private final OutboundConnector connector;
    private final Db db;

    public WebhookNotifier(AppConfig config, HttpTransport transport, RetryPolicy retry, Db db) {
        this.url = config.get(AppConfig.WECOM_WEBHOOK_URL);
        this.connector = new HttpOutboundConnector("wecom-webhook", transport, retry, db, Duration.ofSeconds(10));
        this.db = db;
    }

    /** 返回是否送达；未配置 webhook 时仅本地留痕，不伪造成功。 */
    public boolean send(String repairNo, String nodeKey, String message) {
        if (url == null || url.isBlank()) {
            db.events.append(repairNo, nodeKey, "system", "NOTIFY_NOT_CONFIGURED",
                    "未配置 WECOM_WEBHOOK_URL，通知未送达");
            return false;
        }
        String body = Json.obj().put("msgtype", "text")
                .put("text", Json.obj().put("content", message)).toString();
        OutboundConnector.Response response = connector.execute(new OutboundConnector.Request(
                "wecomNotify", url, "POST", Map.of("Content-Type", "application/json"),
                body, repairNo, null));
        if (response.ok()) {
            db.events.append(repairNo, nodeKey, "system", "NOTIFY_DELIVERED", message);
            return true;
        }
        db.incidents.save(Incident.create("INC-" + UUID.randomUUID().toString().substring(0, 12),
                repairNo, nodeKey, Incident.OUTBOUND_FAILED, "催办未送达：" + response.reason()));
        db.events.append(repairNo, nodeKey, "system", "NOTIFY_FAILED",
                "催办未送达：" + response.reason());
        return false;
    }
}
