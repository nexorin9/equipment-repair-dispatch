package org.chaosforge.repair.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 写出器（不引第三方库，避免为写一个 JSON 拖进整条依赖链）。
 * 只支持本项目产物用到的类型：字符串 / 数字 / 布尔 / null / 对象 / 数组。
 */
public final class Json {

    private Json() {
    }

    public static Obj obj() {
        return new Obj();
    }

    public static Arr arr() {
        return new Arr();
    }

    public static final class Obj {
        private final Map<String, Object> map = new LinkedHashMap<>();

        public Obj put(String key, Object value) {
            map.put(key, value);
            return this;
        }

        public Obj put(String key, long value) {
            map.put(key, value);
            return this;
        }

        public Obj put(String key, boolean value) {
            map.put(key, value);
            return this;
        }

        /** 值为 null 时写入 JSON null（不跳过，便于下游区分「无值」与「字段缺失」）。 */
        public Obj put(String key, Long value) {
            map.put(key, value);
            return this;
        }

        public boolean isEmpty() {
            return map.isEmpty();
        }

        public String toPretty() {
            StringBuilder sb = new StringBuilder();
            write(sb, this, 0);
            sb.append('\n');
            return sb.toString();
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            write(sb, this, 0);
            return sb.toString();
        }
    }

    public static final class Arr {
        private final List<Object> items = new ArrayList<>();

        public Arr add(Object value) {
            items.add(value);
            return this;
        }

        public int size() {
            return items.size();
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            writeArr(sb, items, 0);
            return sb.toString();
        }
    }

    @SuppressWarnings("unchecked")
    private static void write(StringBuilder sb, Object value, int indent) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Obj obj) {
            writeObj(sb, obj.map, indent);
        } else if (value instanceof Arr arr) {
            writeArr(sb, arr.items, indent);
        } else if (value instanceof Map<?, ?> map) {
            writeObj(sb, (Map<String, Object>) map, indent);
        } else if (value instanceof List<?> list) {
            writeArr(sb, list, indent);
        } else if (value instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (value instanceof Number n) {
            sb.append(n);
        } else {
            writeString(sb, value.toString());
        }
    }

    private static void writeObj(StringBuilder sb, Map<String, Object> map, int indent) {
        if (map.isEmpty()) {
            sb.append("{}");
            return;
        }
        sb.append("{\n");
        int i = 0;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            pad(sb, indent + 1);
            writeString(sb, e.getKey());
            sb.append(": ");
            write(sb, e.getValue(), indent + 1);
            if (++i < map.size()) {
                sb.append(',');
            }
            sb.append('\n');
        }
        pad(sb, indent);
        sb.append('}');
    }

    private static void writeArr(StringBuilder sb, List<?> list, int indent) {
        if (list.isEmpty()) {
            sb.append("[]");
            return;
        }
        sb.append("[\n");
        for (int i = 0; i < list.size(); i++) {
            pad(sb, indent + 1);
            write(sb, list.get(i), indent + 1);
            if (i + 1 < list.size()) {
                sb.append(',');
            }
            sb.append('\n');
        }
        pad(sb, indent);
        sb.append(']');
    }

    private static void pad(StringBuilder sb, int indent) {
        sb.append("  ".repeat(indent));
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }
}
