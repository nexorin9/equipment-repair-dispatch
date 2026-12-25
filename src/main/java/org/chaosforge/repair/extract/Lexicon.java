package org.chaosforge.repair.extract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 词表读取：设备类别 / 故障现象 / 部件候选。
 *
 * <p>词表放在 dictionaries/ 下的 CSV 里（可替换、可核对），本类只负责读与匹配。
 * 词表命中一律带来源标记「词表命中」，与模型建议区分（模型建议在本轮不启用）。
 */
public final class Lexicon {

    /** 设备类别。 */
    public record DeviceCategory(String code, String name, String tier, List<String> aliases) {
    }

    /** 故障现象。 */
    public record Symptom(String code, String term, String text, String severityHint) {
    }

    /** 部件候选（aliases 为可匹配的别名词）。 */
    public record Component(String code, String name, String category, List<String> aliases) {
        public String term() {
            return aliases.isEmpty() ? "" : aliases.get(0);
        }
    }

    private final List<DeviceCategory> devices;
    private final List<Symptom> symptoms;
    private final List<Component> components;

    public Lexicon(List<DeviceCategory> devices, List<Symptom> symptoms, List<Component> components) {
        this.devices = devices;
        this.symptoms = symptoms;
        this.components = components;
    }

    public static Lexicon load(Path dictDir) throws IOException {
        List<DeviceCategory> devices = new ArrayList<>();
        for (String[] row : readCsv(dictDir.resolve("device-categories.csv"))) {
            if (row.length < 4) {
                continue;
            }
            devices.add(new DeviceCategory(row[0], row[1], row[2], List.of(row[3].split("\\|"))));
        }
        List<Symptom> symptoms = new ArrayList<>();
        for (String[] row : readCsv(dictDir.resolve("symptom-terms.csv"))) {
            if (row.length < 4) {
                continue;
            }
            symptoms.add(new Symptom(row[0], row[1], row[2], row[3]));
        }
        List<Component> components = new ArrayList<>();
        for (String[] row : readCsv(dictDir.resolve("component-terms.csv"))) {
            if (row.length < 4) {
                continue;
            }
            components.add(new Component(row[0], row[1], row[2], List.of(row[3].split("\\|"))));
        }
        return new Lexicon(devices, symptoms, components);
    }

    /** 读 CSV（第一行是表头，# 开头为注释行）。 */
    static List<String[]> readCsv(Path file) throws IOException {
        List<String[]> rows = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return rows;
        }
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (String line : lines) {
            String s = line.strip();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            if (s.startsWith("code,") || s.startsWith("term,") || s.startsWith("category,")) {
                continue;
            }
            rows.add(s.split(",", -1));
        }
        return rows;
    }

    public List<DeviceCategory> devices() {
        return devices;
    }

    public List<Symptom> symptoms() {
        return symptoms;
    }

    public List<Component> components() {
        return components;
    }

    /** 命中的设备类别（按别名长度优先，长别名更具体）。 */
    public List<DeviceCategory> matchDevices(String text) {
        Map<String, DeviceCategory> hit = new LinkedHashMap<>();
        for (DeviceCategory d : devices) {
            for (String alias : d.aliases()) {
                if (!alias.isBlank() && text.contains(alias)) {
                    hit.putIfAbsent(d.code(), d);
                }
            }
        }
        List<DeviceCategory> out = new ArrayList<>(hit.values());
        out.sort(Comparator.comparingInt((DeviceCategory d) -> -maxAliasLen(d)).thenComparing(DeviceCategory::code));
        return out;
    }

    /** 命中的现象（取最长的命中词，避免「黑屏」被「屏」覆盖）。 */
    public List<Symptom> matchSymptoms(String text) {
        List<Symptom> out = new ArrayList<>();
        for (Symptom s : symptoms) {
            if (!s.term().isBlank() && text.contains(s.term())) {
                out.add(s);
            }
        }
        out.sort(Comparator.comparingInt((Symptom s) -> -s.term().length()).thenComparing(Symptom::code));
        return out;
    }

    /** 命中的部件候选（任一别名命中即算）。 */
    public List<Component> matchComponents(String text) {
        List<Component> out = new ArrayList<>();
        for (Component c : components) {
            for (String alias : c.aliases()) {
                if (!alias.isBlank() && text.contains(alias)) {
                    out.add(c);
                    break;
                }
            }
        }
        out.sort(Comparator.comparingInt((Component c) -> -maxAliasLen(c)).thenComparing(Component::code));
        return out;
    }

    private int maxAliasLen(Component c) {
        int max = 0;
        for (String a : c.aliases()) {
            max = Math.max(max, a.length());
        }
        return max;
    }

    private int maxAliasLen(DeviceCategory d) {
        int max = 0;
        for (String a : d.aliases()) {
            max = Math.max(max, a.length());
        }
        return max;
    }
}
