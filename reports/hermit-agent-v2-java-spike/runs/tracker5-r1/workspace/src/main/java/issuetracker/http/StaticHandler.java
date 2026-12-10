package issuetracker.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Serves the frontend from the classpath (bundled inside the jar).
 * "/" and "/index.html" serve the main page; anything else is a static
 * asset (e.g. /vue.global.prod.js). Unknown paths fall back to index.html
 * so the SPA keeps working on refresh.
 */
public class StaticHandler implements HttpHandler {
    private final String indexResource;

    public StaticHandler() {
        this.indexResource = "/static/index.html";
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            String path = URLDecoder.decode(ex.getRequestURI().getPath(), StandardCharsets.UTF_8);
            if (path.equals("/")) path = "/index.html";
            String resource = path.startsWith("/static") ? path : "/static" + path;
            byte[] bytes = load(resource);
            if (bytes == null && !path.equals("/index.html")) {
                // SPA fallback: serve the main page for unknown routes.
                bytes = load(indexResource);
            }
            if (bytes == null) {
                HttpUtil.sendError(ex, 404, "Not found");
                return;
            }
            String contentType = contentType(resource);
            ex.getResponseHeaders().set("Content-Type", contentType);
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        } finally {
            ex.close();
        }
    }

    private byte[] load(String resource) {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            if (in == null) return null;
            return in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }

    private static String contentType(String path) {
        if (path.endsWith(".html")) return "text/html; charset=utf-8";
        if (path.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (path.endsWith(".css")) return "text/css; charset=utf-8";
        if (path.endsWith(".json")) return "application/json; charset=utf-8";
        return "application/octet-stream";
    }
}
