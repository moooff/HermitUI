package issuetracker.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Serves the frontend from the static/ directory (or the copy inside the jar). */
public class StaticHandler implements HttpHandler {

    private static final Map<String, String> TYPES = Map.of(
        "html", "text/html; charset=utf-8",
        "js", "text/javascript; charset=utf-8",
        "css", "text/css; charset=utf-8",
        "json", "application/json; charset=utf-8",
        "png", "image/png",
        "svg", "image/svg+xml",
        "ico", "image/x-icon");

    private final Path root;

    public StaticHandler(Path root) {
        this.root = root;
    }

    @Override
    public void handle(HttpExchange exchange) throws java.io.IOException {
        try {
            String path = URLDecoder.decode(exchange.getRequestURI().getPath(), StandardCharsets.UTF_8);
            if (path.equals("/")) path = "/index.html";
            // block path traversal
            Path file = root.resolve(path.substring(1)).normalize();
            if (!file.startsWith(root)) {
                send(exchange, 403, "forbidden", null);
                return;
            }
            if (Files.isDirectory(file)) file = file.resolve("index.html");
            if (!Files.isRegularFile(file)) {
                send(exchange, 404, "not found: " + path, null);
                return;
            }
            byte[] bytes = Files.readAllBytes(file);
            String ext = file.getFileName().toString().toLowerCase();
            int dot = ext.lastIndexOf('.');
            String type = dot < 0 ? "application/octet-stream" : TYPES.getOrDefault(ext.substring(dot + 1), "application/octet-stream");
            exchange.getResponseHeaders().set("Content-Type", type);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (Exception e) {
            try { send(exchange, 500, "internal error: " + e, null); }
            catch (Exception ignored) { }
        } finally {
            exchange.close();
        }
    }

    private static void send(HttpExchange exchange, int status, String message, byte[] body) throws java.io.IOException {
        byte[] bytes = body != null ? body : message.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
