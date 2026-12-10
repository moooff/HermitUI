package issuetracker.http;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Serves static files (the frontend) from inside the jar or from disk. */
public class StaticHandler implements HttpHandler {
    private final String resourceDir;   // e.g. "/static" inside the jar
    private final Path diskDir;         // optional folder on disk (overrides jar)

    public StaticHandler(String resourceDir, Path diskDir) {
        this.resourceDir = resourceDir;
        this.diskDir = diskDir;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        if (!path.matches("/[A-Za-z0-9._/\\-]*")) { send(ex, 400, "bad path".getBytes(StandardCharsets.UTF_8), "text/plain"); return; }

        byte[] data = null;
        if (diskDir != null) {
            Path p = diskDir.resolve(path.substring(1)).normalize();
            if (p.startsWith(diskDir) && Files.isRegularFile(p)) data = Files.readAllBytes(p);
        }
        if (data == null) {
            try (InputStream in = StaticHandler.class.getResourceAsStream(resourceDir + path)) {
                if (in != null) data = in.readAllBytes();
            }
        }
        if (data == null) { send(ex, 404, "not found".getBytes(StandardCharsets.UTF_8), "text/plain"); return; }
        send(ex, 200, data, contentType(path));
    }

    private static String contentType(String path) {
        if (path.endsWith(".html")) return "text/html; charset=utf-8";
        if (path.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (path.endsWith(".css")) return "text/css; charset=utf-8";
        if (path.endsWith(".svg")) return "image/svg+xml";
        if (path.endsWith(".json")) return "application/json; charset=utf-8";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }

    private static void send(HttpExchange ex, int code, byte[] data, String type) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(code, data.length == 0 ? -1 : data.length);
        if (data.length > 0) try (OutputStream os = ex.getResponseBody()) { os.write(data); }
    }
}
