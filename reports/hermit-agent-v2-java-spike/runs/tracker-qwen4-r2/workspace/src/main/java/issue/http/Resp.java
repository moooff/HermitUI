package issue.http;

import java.util.LinkedHashMap;
import java.util.Map;

/** Builds the JSON documents the API returns; keeps key order stable and readable. */
public final class Resp {

    private Resp() {
    }

    /** A fresh mutable object (insertion-ordered). */
    public static Map<String, Object> object() {
        return new LinkedHashMap<>();
    }

    /** {@code {"name": value}} */
    public static Map<String, Object> of(String key, Object value) {
        Map<String, Object> m = object();
        m.put(key, value);
        return m;
    }

    /** An error document: {@code {"error": {"code": ..., "message": ...}}}. */
    public static Map<String, Object> error(int status, String code, String message) {
        Map<String, Object> error = object();
        error.put("code", code);
        error.put("message", message);
        error.put("status", status);
        return of("error", error);
    }

    /** A page document: items plus the total the filters match, so the UI can show "1-20 of 57". */
    public static Map<String, Object> page(java.util.List<?> items, int total, int limit, int offset) {
        Map<String, Object> m = object();
        m.put("items", items);
        m.put("total", total);
        m.put("limit", limit);
        m.put("offset", offset);
        return m;
    }
}
