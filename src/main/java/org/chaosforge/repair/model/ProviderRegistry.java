package org.chaosforge.repair.model;

import java.util.LinkedHashMap;
import java.util.Map;

/** Provider 注册表：按配置切换，不需要改业务代码。 */
public final class ProviderRegistry {

    private final Map<String, Provider> providers = new LinkedHashMap<>();

    public ProviderRegistry register(Provider provider) {
        providers.put(provider.name(), provider);
        return this;
    }

    public Provider get(String name) {
        Provider p = providers.get(name);
        if (p == null) {
            throw new IllegalArgumentException("未注册的 Provider：" + name + "；已注册 " + providers.keySet());
        }
        return p;
    }

    public boolean has(String name) {
        return providers.containsKey(name);
    }

    public Map<String, Provider> all() {
        return Map.copyOf(providers);
    }
}
