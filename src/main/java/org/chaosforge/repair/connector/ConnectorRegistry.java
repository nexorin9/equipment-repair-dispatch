package org.chaosforge.repair.connector;

import java.util.LinkedHashMap;
import java.util.Map;

/** 显式连接器注册表；不做 ServiceLoader 扫描。 */
public final class ConnectorRegistry {

    private final Map<String, OutboundConnector> connectors = new LinkedHashMap<>();

    public ConnectorRegistry register(OutboundConnector connector) {
        connectors.put(connector.name(), connector);
        return this;
    }

    public OutboundConnector get(String name) {
        OutboundConnector c = connectors.get(name);
        if (c == null) {
            throw new IllegalArgumentException("连接器未注册：" + name + "；已注册 " + connectors.keySet());
        }
        return c;
    }

    public Map<String, OutboundConnector> all() {
        return Map.copyOf(connectors);
    }
}
