package it.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Serves the frontend. Files are looked up on the classpath (inside the jar)
 *  first, then on disk (for development). */
public class StaticHandler implements HttpHandler {

    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8",
            "js", "application/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "svg", "image/svg+xml",
            "png", "image/png",
            "ico", "image/x-icon",
            "json", "application/json; charset=utf-8");

    private final Path webRoot;

    public StaticHandler(Path webRoot) {
        this.webRoot = webRoot;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            handleInner(ex);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            ex.sendResponseHeaders(500, -1);
        }
    }

    private void handleInner(HttpExchange ex) throws Exception {
        String path = URLDecoder.decode(ex.getRequestURI().getPath(), StandardCharsets.UTF_8);
        if (path.equals("/")) path = "/index.html";

        // Normalise: no '..', no absolute paths.
        String rel = path.substring(1).replace('\\', '/');
        if (rel.contains("..")) {
            ex.sendResponseHeaders(403, -1);
            return;
        }

        byte[] body = load(rel);
        if (body == null) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        int dot = rel.lastIndexOf('.');
        String type = dot >= 0 ? TYPES.getOrDefault(rel.substring(dot + 1).toLowerCase(),
                "application/octet-stream") : "application/octet-stream";
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }

    private byte[] load(String rel) throws Exception {
        // 1. Classpath (works when running from the jar).
        try (InputStream in = StaticHandler.class.getResourceAsStream("/static/" + rel)) {
            if (in != null) return in.readAllBytes();
        }
        // 2. Disk (development layout).
        Path p = webRoot.resolve(rel).normalize();
        if (Files.isRegularFile(p)) {
            return Files.readAllBytes(p);
        }
        return null;
    }
}
