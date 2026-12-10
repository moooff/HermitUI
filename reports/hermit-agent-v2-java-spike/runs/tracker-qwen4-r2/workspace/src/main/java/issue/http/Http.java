package issue.http;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;

import issue.model.ApiError;

/**
 * The HTTP plumbing every handler shares: reading the body, parsing the query string, writing JSON
 * and turning service exceptions into status codes.
 */
public final class Http {

    private Http() {
    }

    /** Reads the whole request body as text (UTF-8). */
    public static String body(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The request body parsed as a JSON object, or {@code null} when there is no body. */
    public static Map<String, Object> jsonBody(HttpExchange ex) throws IOException {
        String text = body(ex);
        if (text.isBlank()) {
            return null;
        }
        return Json.parseObject(text);
    }

    /** Query parameters of the request, first value wins, keys lower-cased. */
    public static Map<String, String> query(HttpExchange ex) {
        Map<String, String> out = new LinkedHashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            String k = decode(key).toLowerCase();
            out.putIfAbsent(k, decode(value));
        }
        return out;
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    /** Reads a paging parameter; invalid or out-of-range values fall back to the default. */
    public static int intParam(Map<String, String> query, String key, int fallback, int min, int max) {
        String raw = query.get(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            if (v < min || v > max) {
                return fallback;
            }
            return v;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Writes a JSON response with the given status. */
    public static void json(HttpExchange ex, int status, Object payload) throws IOException {
        byte[] bytes = Json.write(payload).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    /**
     * Runs {@code work} and maps its outcome to a response: the returned value is sent with
     * {@code createdStatus} (201 for creations, 200 otherwise); a {@code null} result is 204 with
     * no body unless {@code emptyResponse} asks for 200. {@link ApiError} becomes its own status,
     * and anything else is a 500 with a short message.
     */
    public static void handle(HttpExchange ex, int createdStatus, boolean emptyResponse, ThrowingWork work) {
        try {
            Object result = work.run();
            if (result == null) {
                if (emptyResponse) {
                    json(ex, 200, Resp.of("deleted", true));
                } else {
                    ex.sendResponseHeaders(204, -1);
                    ex.close();
                }
                return;
            }
            json(ex, createdStatus, result);
        } catch (ApiError e) {
            try {
                json(ex, e.status(), Resp.error(e.status(), e.code(), e.getMessage()));
            } catch (IOException ignored) {
                // client went away; nothing to report
            }
        } catch (IllegalArgumentException e) {
            try {
                json(ex, 400, Resp.error(400, "bad_request", e.getMessage()));
            } catch (IOException ignored) {
                // ignore
            }
        } catch (Exception e) {
            e.printStackTrace();
            try {
                json(ex, 500, Resp.error(500, "internal_error", "unexpected server error: " + e.getMessage()));
            } catch (IOException ignored) {
                // ignore
            }
        }
    }

    /** Reads a field as text, {@code null} when absent; rejects non-string values with 400. */
    public static String stringField(Map<String, Object> obj, String key) {
        return Json.stringField(obj, key);
    }

    /** A request handler that may fail. */
    public interface ThrowingWork {
        Object run() throws Exception;
    }
}
