package shop.http;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Serves the frontend from the classpath (static/ inside the jar) or from disk. */
public class StaticHandler {
    private final App app;
    private final Path staticDir;

    public StaticHandler(App app) {
        this.app = app;
        Path dir = Path.of("static");
        this.staticDir = Files.isDirectory(dir) ? dir : null;
    }

    public void serve(HttpExchange ex, String path) throws IOException {
        if (!"GET".equals(ex.getRequestMethod()) && !"HEAD".equals(ex.getRequestMethod())) {
            app.sendError(ex, 405, "method not allowed");
            return;
        }
        String rel = path.equals("/") ? "index.html" : path.substring(1);
        if (rel.contains("..")) { app.sendError(ex, 400, "bad path"); return; }
        byte[] body = load(rel);
        if (body == null) {
            if (rel.contains(".")) { app.sendError(ex, 404, "not found"); return; }
            body = load("index.html"); // SPA fallback
            if (body == null) { app.sendError(ex, 404, "not found"); return; }
            rel = "index.html";
        }
        app.send(ex, 200, contentType(rel), new String(body, java.nio.charset.StandardCharsets.UTF_8));
    }

    private byte[] load(String rel) {
        if (staticDir != null) {
            Path p = staticDir.resolve(rel).normalize();
            if (p.startsWith(staticDir) && Files.isRegularFile(p)) {
                try { return Files.readAllBytes(p); } catch (IOException ignored) {}
            }
        }
        try (InputStream in = StaticHandler.class.getResourceAsStream("/static/" + rel)) {
            if (in != null) return in.readAllBytes();
        } catch (IOException ignored) {}
        return null;
    }

    private String contentType(String rel) {
        String r = rel.toLowerCase();
        if (r.endsWith(".html")) return "text/html";
        if (r.endsWith(".js")) return "text/javascript";
        if (r.endsWith(".css")) return "text/css";
        if (r.endsWith(".svg")) return "image/svg+xml";
        if (r.endsWith(".png")) return "image/png";
        if (r.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }
}
