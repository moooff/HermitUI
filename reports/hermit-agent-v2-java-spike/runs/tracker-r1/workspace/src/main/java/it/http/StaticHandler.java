package it.http;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Serves static files from a directory (the frontend), with a directory index. */
public class StaticHandler {
    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8",
            "js", "application/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "json", "application/json; charset=utf-8",
            "svg", "image/svg+xml",
            "png", "image/png",
            "ico", "image/x-icon");

    private final Path root;

    public StaticHandler(Path root) {
        this.root = root;
    }

    public void handle(HttpExchange ex) throws IOException {
        try {
            String raw = URLDecoder.decode(ex.getRequestURI().getPath(), StandardCharsets.UTF_8);
            if (raw.equals("/")) raw = "/index.html";
            Path file = root.resolve(raw.substring(1)).normalize();
            if (!file.startsWith(root)) {
                send(ex, 403, "Forbidden", "text/plain; charset=utf-8");
                return;
            }
            if (Files.isDirectory(file)) {
                file = file.resolve("index.html");
            }
            if (!Files.isRegularFile(file)) {
                send(ex, 404, "Not found", "text/plain; charset=utf-8");
                return;
            }
            byte[] bytes = Files.readAllBytes(file);
            String type = TYPES.getOrDefault(ext(file.getFileName().toString()),
                    "application/octet-stream");
            ex.getResponseHeaders().set("Content-Type", type);
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        } catch (Exception e) {
            send(ex, 500, "Internal error", "text/plain; charset=utf-8");
        }
    }

    private static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase();
    }

    private static void send(HttpExchange ex, int status, String body, String type) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
