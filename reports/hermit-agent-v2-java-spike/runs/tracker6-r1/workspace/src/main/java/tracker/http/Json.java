package tracker.http;

import java.util.List;
import java.util.Map;

/** Minimal JSON helpers: escape on write, a small recursive-descent parser on read. */
final class Json {

    private Json() {
    }

    static String escape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                case '\b' -> b.append("\\b");
                case '\f' -> b.append("\\f");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.toString();
    }

    // ---- parser ----

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s;
        }

        Object parse() {
            Object v = value();
            skipWs();
            if (i < s.length()) throw new IllegalArgumentException("Trailing characters in JSON");
            return v;
        }

        private void skipWs() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        private Object value() {
            skipWs();
            if (i >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> obj();
                case '[' -> arr();
                case '"' -> str();
                case 't' -> expect("true");
                case 'f' -> expect("false");
                case 'n' -> expect("null");
                default -> num();
            };
        }

        private Map<String, Object> obj() {
            java.util.LinkedHashMap<String, Object> m = new java.util.LinkedHashMap<>();
            i++; // {
            skipWs();
            if (peek() == '}') { i++; return m; }
            while (true) {
                skipWs();
                String key = str();
                skipWs();
                if (s.charAt(i) != ':') throw new IllegalArgumentException("Expected ':'");
                i++;
                m.put(key, value());
                skipWs();
                char c = s.charAt(i);
                if (c == ',') { i++; continue; }
                if (c == '}') { i++; break; }
                throw new IllegalArgumentException("Expected ',' or '}'");
            }
            return m;
        }

        private List<Object> arr() {
            java.util.ArrayList<Object> l = new java.util.ArrayList<>();
            i++; // [
            skipWs();
            if (peek() == ']') { i++; return l; }
            while (true) {
                l.add(value());
                skipWs();
                char c = s.charAt(i);
                if (c == ',') { i++; continue; }
                if (c == ']') { i++; break; }
                throw new IllegalArgumentException("Expected ',' or ']'");
            }
            return l;
        }

        private String str() {
            if (s.charAt(i) != '"') throw new IllegalArgumentException("Expected string");
            i++;
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = s.charAt(i++);
                if (c == '"') break;
                if (c == '\\') {
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"' -> b.append('"');
                        case '\\' -> b.append('\\');
                        case '/' -> b.append('/');
                        case 'n' -> b.append('\n');
                        case 'r' -> b.append('\r');
                        case 't' -> b.append('\t');
                        case 'b' -> b.append('\b');
                        case 'f' -> b.append('\f');
                        case 'u' -> {
                            b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> throw new IllegalArgumentException("Bad escape");
                    }
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }

        private Object num() {
            int start = i;
            while (i < s.length() && "0123456789+-.".indexOf(s.charAt(i)) >= 0) i++;
            String tok = s.substring(start, i);
            if (tok.contains(".") || tok.contains("e") || tok.contains("E")) return Double.parseDouble(tok);
            try {
                return Long.parseLong(tok);
            } catch (NumberFormatException e) {
                return Double.parseDouble(tok);
            }
        }

        private Object expect(String word) {
            if (!s.startsWith(word, i)) throw new IllegalArgumentException("Bad literal");
            i += word.length();
            return word;
        }

        private char peek() {
            if (i >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            return s.charAt(i);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parse(String s) {
        if (s == null || s.isBlank()) return new java.util.LinkedHashMap<>();
        Object v = new Parser(s).parse();
        if (v instanceof Map) return (Map<String, Object>) v;
        throw new IllegalArgumentException("Expected JSON object");
    }

    static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v == null ? null : v.toString();
    }

    static String strOr(Map<String, Object> m, String key, String def) {
        String v = str(m, key);
        return v == null ? def : v;
    }

    static Long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
