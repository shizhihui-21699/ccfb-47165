package rc.tac.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 极小 JSON 工具：支持 Map/List/String/Number/Boolean/null 的序列化，
 * 以及一个递归下降解析器。项目不引入任何第三方依赖（机房无互联网）。
 */
public final class Json {

    private Json() {}

    public static String write(Object o) {
        StringBuilder sb = new StringBuilder();
        writeValue(sb, o);
        return sb.toString();
    }

    /** 带缩进的美化输出，用于 plan.json。 */
    public static String pretty(Object o) {
        StringBuilder sb = new StringBuilder();
        prettyValue(sb, o, 0);
        sb.append('\n');
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void writeValue(StringBuilder sb, Object o) {
        if (o == null) {
            sb.append("null");
        } else if (o instanceof String s) {
            writeString(sb, s);
        } else if (o instanceof Boolean b) {
            sb.append(b.booleanValue());
        } else if (o instanceof Number n) {
            writeNumber(sb, n);
        } else if (o instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(sb, String.valueOf(e.getKey()));
                sb.append(':');
                writeValue(sb, e.getValue());
            }
            sb.append('}');
        } else if (o instanceof Iterable<?> it) {
            sb.append('[');
            boolean first = true;
            for (Object x : it) {
                if (!first) sb.append(',');
                first = false;
                writeValue(sb, x);
            }
            sb.append(']');
        } else if (o.getClass().isArray()) {
            List<Object> list = new ArrayList<>();
            if (o instanceof Object[] arr) {
                for (Object x : arr) list.add(x);
            } else {
                int len = java.lang.reflect.Array.getLength(o);
                for (int i = 0; i < len; i++) list.add(java.lang.reflect.Array.get(o, i));
            }
            writeValue(sb, list);
        } else {
            writeString(sb, o.toString());
        }
    }

    private static void writeNumber(StringBuilder sb, Number n) {
        if (n instanceof Double d || n instanceof Float f) {
            double dbl = n.doubleValue();
            if (Double.isNaN(dbl) || Double.isInfinite(dbl)) {
                sb.append("null");
            } else if (dbl == Math.rint(dbl) && Math.abs(dbl) < 1e15) {
                sb.append(Long.toString((long) dbl));
            } else {
                String s = String.format(Locale.ROOT, "%.4f", dbl);
                if (s.contains(".")) {
                    s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
                }
                sb.append(s);
            }
        } else {
            sb.append(n.toString());
        }
    }

    static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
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

    @SuppressWarnings("unchecked")
    private static void prettyValue(StringBuilder sb, Object o, int indent) {
        String pad = "  ".repeat(indent);
        String padIn = "  ".repeat(indent + 1);
        if (o instanceof Map<?, ?> m) {
            if (m.isEmpty()) { sb.append("{}"); return; }
            sb.append('{').append('\n');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(",\n");
                first = false;
                sb.append(padIn);
                writeString(sb, String.valueOf(e.getKey()));
                sb.append(": ");
                prettyValue(sb, e.getValue(), indent + 1);
            }
            sb.append('\n').append(pad).append('}');
        } else if (o instanceof Iterable<?> it) {
            List<Object> list = new ArrayList<>();
            it.forEach(list::add);
            if (list.isEmpty()) { sb.append("[]"); return; }
            sb.append('[').append('\n');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(",\n");
                sb.append(padIn);
                prettyValue(sb, list.get(i), indent + 1);
            }
            sb.append('\n').append(pad).append(']');
        } else {
            writeValue(sb, o);
        }
    }

    // ------------------------------------------------------------------
    // 解析
    // ------------------------------------------------------------------

    public static Object parse(String text) {
        Parser p = new Parser(text);
        Object v = p.parseValue();
        p.skipWs();
        if (p.i < p.s.length()) {
            throw new IllegalArgumentException("JSON 解析后仍有多余字符 at " + p.i + ": " +
                    p.s.substring(p.i, Math.min(p.s.length(), p.i + 40)));
        }
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map<?, ?> m)) throw new IllegalArgumentException("期望 JSON 对象");
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue());
        return out;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> parseObjectList(String text) {
        Object v = parse(text);
        List<Map<String, Object>> out = new ArrayList<>();
        if (v instanceof List<?> list) {
            for (Object x : list) out.add((Map<String, Object>) x);
        }
        return out;
    }

    /** 从 Map 中取字符串，缺失给默认值。 */
    public static String str(Map<String, Object> m, String key, String def) {
        Object v = m.get(key);
        return v == null ? def : String.valueOf(v);
    }

    public static double num(Map<String, Object> m, String key, double def) {
        Object v = m.get(key);
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    public static int integer(Map<String, Object> m, String key, int def) {
        return (int) num(m, key, def);
    }

    private static final class Parser {
        final String s;
        int i;

        Parser(String s) { this.s = s; }

        void skipWs() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        char peek() {
            skipWs();
            if (i >= s.length()) throw new IllegalArgumentException("JSON 意外结束");
            return s.charAt(i);
        }

        Object parseValue() {
            char c = peek();
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't', 'f' -> parseBool();
                case 'n' -> parseNull();
                default -> parseNumber();
            };
        }

        Map<String, Object> parseObject() {
            Map<String, Object> m = new LinkedHashMap<>();
            expect('{');
            skipWs();
            if (peek() == '}') { i++; return m; }
            while (true) {
                skipWs();
                String key = parseString();
                skipWs();
                expect(':');
                Object val = parseValue();
                m.put(key, val);
                skipWs();
                char c = s.charAt(i++);
                if (c == '}') break;
                if (c != ',') throw new IllegalArgumentException("JSON 对象期望 , 或 } at " + i);
            }
            return m;
        }

        List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            expect('[');
            skipWs();
            if (peek() == ']') { i++; return list; }
            while (true) {
                list.add(parseValue());
                skipWs();
                char c = s.charAt(i++);
                if (c == ']') break;
                if (c != ',') throw new IllegalArgumentException("JSON 数组期望 , 或 ] at " + i);
            }
            return list;
        }

        String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            String hex = s.substring(i, i + 4);
                            i += 4;
                            sb.append((char) Integer.parseInt(hex, 16));
                        }
                        default -> throw new IllegalArgumentException("非法转义 \\" + e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("JSON 字符串未闭合");
        }

        Boolean parseBool() {
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            throw new IllegalArgumentException("非法布尔值 at " + i);
        }

        Object parseNull() {
            if (s.startsWith("null", i)) { i += 4; return null; }
            throw new IllegalArgumentException("非法 null at " + i);
        }

        Number parseNumber() {
            int start = i;
            while (i < s.length() && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            String token = s.substring(start, i);
            if (token.isEmpty()) throw new IllegalArgumentException("非法数字 at " + start);
            if (token.contains(".") || token.contains("e") || token.contains("E")) {
                return Double.parseDouble(token);
            }
            long lv = Long.parseLong(token);
            if (lv >= Integer.MIN_VALUE && lv <= Integer.MAX_VALUE) return (int) lv;
            return lv;
        }

        void expect(char c) {
            skipWs();
            if (i >= s.length() || s.charAt(i) != c) {
                throw new IllegalArgumentException("期望 '" + c + "' at " + i + "，实际: " +
                        (i < s.length() ? s.charAt(i) : "EOF"));
            }
            i++;
        }
    }
}
