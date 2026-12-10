package shop.http;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal JSON: parse to Map/List/String/Number/Boolean/null, serialize back. */
public final class Json {
    private Json() {}

    // ---------- parsing ----------

    public static Object parse(String s) {
        int[] pos = {0};
        Object v = value(s, pos);
        skipWs(s, pos);
        if (pos[0] < s.length()) throw new RuntimeException("trailing characters in JSON");
        return v;
    }

    private static Object value(String s, int[] pos) {
        skipWs(s, pos);
        if (pos[0] >= s.length()) throw new RuntimeException("unexpected end of JSON");
        char c = s.charAt(pos[0]);
        return switch (c) {
            case '{' -> object(s, pos);
            case '[' -> array(s, pos);
            case '"' -> string(s, pos);
            case 't', 'f' -> bool(s, pos);
            case 'n' -> { if (!s.startsWith("null", pos[0])) throw new RuntimeException("bad literal"); pos[0] += 4; yield null; }
            default -> number(s, pos);
        };
    }

    private static Map<String, Object> object(String s, int[] pos) {
        Map<String, Object> m = new LinkedHashMap<>();
        pos[0]++; // {
        skipWs(s, pos);
        if (s.charAt(pos[0]) == '}') { pos[0]++; return m; }
        while (true) {
            skipWs(s, pos);
            String key = string(s, pos);
            skipWs(s, pos);
            if (s.charAt(pos[0]) != ':') throw new RuntimeException("expected ':'");
            pos[0]++;
            m.put(key, value(s, pos));
            skipWs(s, pos);
            char c = s.charAt(pos[0]);
            if (c == ',') { pos[0]++; continue; }
            if (c == '}') { pos[0]++; break; }
            throw new RuntimeException("expected ',' or '}'");
        }
        return m;
    }

    private static List<Object> array(String s, int[] pos) {
        List<Object> a = new ArrayList<>();
        pos[0]++; // [
        skipWs(s, pos);
        if (s.charAt(pos[0]) == ']') { pos[0]++; return a; }
        while (true) {
            a.add(value(s, pos));
            skipWs(s, pos);
            char c = s.charAt(pos[0]);
            if (c == ',') { pos[0]++; continue; }
            if (c == ']') { pos[0]++; break; }
            throw new RuntimeException("expected ',' or ']'");
        }
        return a;
    }

    private static String string(String s, int[] pos) {
        if (s.charAt(pos[0]) != '"') throw new RuntimeException("expected string");
        pos[0]++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            char c = s.charAt(pos[0]++);
            if (c == '"') break;
            if (c == '\\') {
                char e = s.charAt(pos[0]++);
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
                        sb.append((char) Integer.parseInt(s.substring(pos[0], pos[0] + 4), 16));
                        pos[0] += 4;
                    }
                    default -> throw new RuntimeException("bad escape");
                }
            } else sb.append(c);
        }
        return sb.toString();
    }

    private static Boolean bool(String s, int[] pos) {
        if (s.startsWith("true", pos[0])) { pos[0] += 4; return Boolean.TRUE; }
        if (s.startsWith("false", pos[0])) { pos[0] += 5; return Boolean.FALSE; }
        throw new RuntimeException("bad literal");
    }

    private static Number number(String s, int[] pos) {
        int start = pos[0];
        if (pos[0] < s.length() && (s.charAt(pos[0]) == '-' || s.charAt(pos[0]) == '+')) pos[0]++;
        boolean double_ = false;
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]);
            if (c >= '0' && c <= '9') pos[0]++;
            else if (c == '.' || c == 'e' || c == 'E') { double_ = true; pos[0]++; }
            else break;
        }
        String num = s.substring(start, pos[0]);
        if (double_) return Double.parseDouble(num);
        try {
            long l = Long.parseLong(num);
            return l;
        } catch (NumberFormatException e) {
            return Double.parseDouble(num);
        }
    }

    private static void skipWs(String s, int[] pos) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) pos[0]++;
    }

    // ---------- getters ----------

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object o) {
        if (o instanceof Map) return (Map<String, Object>) o;
        throw new RuntimeException("expected JSON object");
    }

    public static Object get(Object o, String key) {
        if (!(o instanceof Map)) return null;
        return ((Map<?, ?>) o).get(key);
    }

    public static String str(Object o, String key) {
        Object v = get(o, key);
        return v == null ? null : String.valueOf(v);
    }

    public static Long lng(Object o, String key, Long def) {
        Object v = get(o, key);
        if (v == null) return def;
        if (v instanceof Number n) return n.longValue();
        try { return Long.parseLong(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { throw new RuntimeException(key + " must be a number"); }
    }

    public static Boolean bool(Object o, String key, Boolean def) {
        Object v = get(o, key);
        if (v == null) return def;
        if (v instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(v));
    }

    // ---------- serialization ----------

    public static String write(Object o) {
        StringBuilder sb = new StringBuilder();
        writeValue(o, sb);
        return sb.toString();
    }

    private static void writeValue(Object o, StringBuilder sb) {
        if (o == null) sb.append("null");
        else if (o instanceof String s) writeString(s, sb);
        else if (o instanceof Number || o instanceof Boolean) sb.append(o);
        else if (o instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(String.valueOf(e.getKey()), sb);
                sb.append(':');
                writeValue(e.getValue(), sb);
            }
            sb.append('}');
        } else if (o instanceof List<?> l) {
            sb.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) sb.append(',');
                writeValue(l.get(i), sb);
            }
            sb.append(']');
        } else if (o instanceof String[] a) {
            sb.append('[');
            for (int i = 0; i < a.length; i++) {
                if (i > 0) sb.append(',');
                writeString(a[i], sb);
            }
            sb.append(']');
        } else writeString(String.valueOf(o), sb);
    }

    private static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }
}
