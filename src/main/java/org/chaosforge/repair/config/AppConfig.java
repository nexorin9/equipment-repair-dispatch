package org.chaosforge.repair.config;

import org.yaml.snakeyaml.Yaml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 运行期配置：环境变量优先，其次项目内 config/ 与 .env.example 给出的键名。
 *
 * <p>凭据一律从环境变量读，代码里不出现任何真实地址与令牌；缺必填项时由调用方显式报错，
 * 不静默用默认值兜底（见 {@link #require(String)}）。
 */
public final class AppConfig {

    /** 资产台账根地址，例如 http://ledger.intra-hospital.local */
    public static final String EQUIPMENT_BASE_URL = "EQUIPMENT_BASE_URL";
    /** 资产台账 Bearer 令牌 */
    public static final String EQUIPMENT_TOKEN = "EQUIPMENT_TOKEN";
    /** 企业微信机器人 webhook（催办 / 升级通知） */
    public static final String WECOM_WEBHOOK_URL = "WECOM_WEBHOOK_URL";
    /** 模型服务根地址（OpenAI-compatible） */
    public static final String MODEL_BASE_URL = "MODEL_BASE_URL";
    /** 模型访问令牌 */
    public static final String MODEL_API_KEY = "MODEL_API_KEY";
    /** 模型名 */
    public static final String MODEL_NAME = "MODEL_NAME";
    /** 单次模型调用超时（毫秒） */
    public static final String MODEL_TIMEOUT_MS = "MODEL_TIMEOUT_MS";
    /** 院内语料目录（domain/corpus） */
    public static final String CORPUS_DIR = "CORPUS_DIR";
    /** 本地工作态数据库（SQLite 文件） */
    public static final String WORK_DB = "WORK_DB";
    /** 产物输出目录 */
    public static final String OUT_DIR = "OUT_DIR";
    /** 规则表路径 */
    public static final String RULES_FILE = "RULES_FILE";
    /** 设备词表目录 */
    public static final String DICT_DIR = "DICT_DIR";

    private final Map<String, String> env;
    private Map<String, Object> yaml = Map.of();

    public AppConfig(Map<String, String> env) {
        this.env = new LinkedHashMap<>(env);
    }

    /** 环境变量优先，项目 config/app.yaml 给默认值；YAML 缺失时保持空配置。 */
    public static AppConfig fromEnv() {
        AppConfig config = new AppConfig(System.getenv());
        Path file = config.home().resolve("config/app.yaml");
        if (Files.isRegularFile(file)) {
            try (var in = Files.newInputStream(file)) {
                Object loaded = new Yaml().load(in);
                if (loaded instanceof Map<?, ?> map) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    map.forEach((k, v) -> copy.put(String.valueOf(k), v));
                    config.yaml = copy;
                }
            } catch (Exception e) {
                throw new ConfigException("读取配置 " + file + " 失败：" + e.getMessage());
            }
        }
        return config;
    }

    /** 点路径读 YAML 值，例如 {@code jobs.maxPoolSize}。 */
    @SuppressWarnings("unchecked")
    public Object yaml(String path) {
        Object current = yaml;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(part);
        }
        return current;
    }

    public String yamlText(String path, String fallback) {
        Object v = yaml(path);
        return v == null ? fallback : String.valueOf(v);
    }

    public int yamlInt(String path, int fallback) {
        Object v = yaml(path);
        if (v instanceof Number n) {
            return n.intValue();
        }
        return fallback;
    }

    public double yamlDouble(String path, double fallback) {
        Object v = yaml(path);
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        return fallback;
    }

    public boolean yamlBool(String path, boolean fallback) {
        Object v = yaml(path);
        return v instanceof Boolean b ? b : fallback;
    }

    public String get(String key, String fallback) {
        String v = env.get(key);
        if (v == null || v.isBlank()) {
            return fallback;
        }
        return v.trim();
    }

    public String get(String key) {
        return get(key, null);
    }

    public boolean has(String key) {
        String v = get(key);
        return v != null;
    }

    /**
     * 取必填配置；缺失时抛出带修复提示的异常，不静默兜底。
     */
    public String require(String key, String fixHint) {
        String v = get(key);
        if (v == null) {
            throw new ConfigException("缺少必填配置 " + key + "：" + fixHint);
        }
        return v;
    }

    /** 项目根目录：优先取 -Derd.home（由 scripts/erd.sh 传入），否则取当前工作目录。 */
    public Path home() {
        String h = System.getProperty("erd.home");
        return Paths.get(h == null || h.isBlank() ? "." : h).toAbsolutePath().normalize();
    }

    /**
     * 语料目录：优先 CORPUS_DIR；否则按项目根向上逐级找 domain/corpus
     * （项目在仓库的 projects/&lt;round&gt;/&lt;project&gt;/ 下时，仓库根在三级之上）。
     */
    public Path corpusDir() {
        String explicit = get(CORPUS_DIR);
        if (explicit != null) {
            return Paths.get(explicit).toAbsolutePath().normalize();
        }
        Path home = home();
        List<Path> candidates = List.of(
                home.resolve("../../../domain/corpus"),
                home.resolve("../../domain/corpus"),
                home.resolve("domain/corpus"),
                Paths.get("domain/corpus").toAbsolutePath().normalize());
        for (Path c : candidates) {
            if (Files.isDirectory(c)) {
                return c.normalize();
            }
        }
        return candidates.get(0).normalize();
    }

    /** 工作态数据库：默认落在项目内 data/ 下。 */
    public Path workDb() {
        return resolve(WORK_DB, "data/equipment-repair.db");
    }

    /** 产物目录：默认落在项目内 out/ 下。 */
    public Path outDir() {
        return resolve(OUT_DIR, "out");
    }

    /** 规则表：默认取项目内 config/rules.yaml。 */
    public Path rulesFile() {
        return resolve(RULES_FILE, "config/rules.yaml");
    }

    /** 设备词表目录：默认取项目内 dictionaries/。 */
    public Path dictDir() {
        return resolve(DICT_DIR, "dictionaries");
    }

    private Path resolve(String key, String relativeDefault) {
        String v = get(key);
        if (v != null) {
            return Paths.get(v).toAbsolutePath().normalize();
        }
        return home().resolve(relativeDefault).normalize();
    }

    public Map<String, String> describe() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String k : new String[]{EQUIPMENT_BASE_URL, EQUIPMENT_TOKEN, WECOM_WEBHOOK_URL,
                MODEL_BASE_URL, MODEL_API_KEY, MODEL_NAME, MODEL_TIMEOUT_MS,
                CORPUS_DIR, WORK_DB, OUT_DIR, RULES_FILE, DICT_DIR}) {
            String v = get(k);
            // 凭据只报「已配置 / 未配置」，不回显值
            out.put(k, v == null ? "未配置" : (k.endsWith("TOKEN") || k.endsWith("API_KEY") ? "已配置" : v));
        }
        return out;
    }

    /** 配置缺失异常。 */
    public static final class ConfigException extends RuntimeException {
        public ConfigException(String message) {
            super(message);
        }
    }

    /** 产物目录必须可写；不可写时给出可执行提示。 */
    public Path ensureOutDir() {
        Path dir = outDir();
        try {
            Files.createDirectories(dir);
        } catch (Exception e) {
            throw new ConfigException("无法创建产物目录 " + dir + "：" + e.getMessage()
                    + "；请检查目录权限或用 OUT_DIR 指定其它可写目录。");
        }
        return dir;
    }
}
