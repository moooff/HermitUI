package tracker.http;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** A parsed request: the path's ids, the query string and the JSON body. */
final class Request {
    static final int MAX_BODY = 1 << 20;

    final HttpExchange ex;
    final String[] parts;     // the path split at '/', without the leading "api"
    private Map<String, Object> body;
    private Map<String, String> query;

    Request(HttpExchange ex, String[] parts) {
        this.ex = ex;
        this.parts = parts;
    }

    long id(int index) {
        try {
            long v = Long.parseLong(parts[index]);
            if (v > 0) return v;
        } catch (NumberFormatException ignored) { }
        throw new HttpError(404, "no such id: " + parts[index]);
    }

    String query(String name) {
        if (query == null) {
            query = new HashMap<>();
            String raw = ex.getRequestURI().getRawQuery();
            if (raw != null) {
                for (String pair : raw.split("&")) {
                    if (pair.isEmpty()) continue;
                    int eq = pair.indexOf('=');
                    String k = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                    String v = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                    query.putIfAbsent(k, v);
                }
            }
        }
        return query.get(name);
    }

    /** A string field of the JSON body; null when absent or null, 400 when it has another type. */
    String field(String name) {
        Object v = body().get(name);
        if (v == null || v instanceof String) return (String) v;
        throw new HttpError(400, name + " must be a string");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> body() {
        if (body != null) return body;
        String text;
        try (InputStream in = ex.getRequestBody()) {
            byte[] bytes = in.readNBytes(MAX_BODY + 1);
            if (bytes.length > MAX_BODY) throw new HttpError(413, "the request body is larger than 1 MiB");
            text = new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new HttpError(400, "cannot read the request body");
        }
        if (text.isBlank()) throw new HttpError(400, "a JSON body is required");
        Object parsed;
        try {
            parsed = Json.parse(text);
        } catch (IllegalArgumentException e) {
            throw new HttpError(400, e.getMessage());
        }
        if (!(parsed instanceof Map)) throw new HttpError(400, "the JSON body must be an object");
        body = (Map<String, Object>) parsed;
        return body;
    }
}
