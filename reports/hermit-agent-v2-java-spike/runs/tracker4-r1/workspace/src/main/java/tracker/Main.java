package tracker;

import com.sun.net.httpserver.HttpServer;
import tracker.http.CommentHandler;
import tracker.http.Http;
import tracker.http.IssueHandler;
import tracker.http.ProjectHandler;
import tracker.repository.CommentRepository;
import tracker.repository.Db;
import tracker.repository.IssueRepository;
import tracker.repository.ProjectRepository;
import tracker.service.IssueService;
import tracker.service.ProjectService;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

public class Main {
    public static void main(String[] args) throws Exception {
        int port = envInt("PORT", 8080);
        String dbFile = env("DB_FILE", "issue-tracker.db");

        Db db = new Db(dbFile);
        ProjectRepository projectRepo = new ProjectRepository(db);
        IssueRepository issueRepo = new IssueRepository(db);
        CommentRepository commentRepo = new CommentRepository(db);

        ProjectService projectService = new ProjectService(projectRepo);
        IssueService issueService = new IssueService(issueRepo, projectRepo);

        ProjectHandler projectHandler = new ProjectHandler(projectService, issueRepo);
        IssueHandler issueHandler = new IssueHandler(issueService, issueRepo);
        CommentHandler commentHandler = new CommentHandler(commentRepo, issueRepo);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();

            if (path.startsWith("/api/")) {
                if (path.matches("/api/projects/\\d+/issues")) {
                    issueHandler.handle(ex);
                } else if (path.startsWith("/api/projects")) {
                    projectHandler.handle(ex);
                } else if (path.matches("/api/issues/\\d+/comments")) {
                    commentHandler.handle(ex);
                } else if (path.startsWith("/api/issues")) {
                    issueHandler.handle(ex);
                } else {
                    Http.sendError(ex, 404, "not found");
                }
                return;
            }

            serveStatic(ex, path);
        });
        server.setExecutor(null);
        server.start();
        System.out.println("Issue tracker listening on http://localhost:" + port + " (db: " + dbFile + ")");
    }

    private static final Map<String, String> MIME = Map.of(
            "html", "text/html; charset=utf-8",
            "js", "application/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "json", "application/json; charset=utf-8",
            "svg", "image/svg+xml",
            "ico", "image/x-icon");

    private static void serveStatic(com.sun.net.httpserver.HttpExchange ex, String path) throws IOException {
        if (!path.startsWith("/")) path = "/" + path;
        if (path.equals("/")) path = "/index.html";
        if (path.contains("..")) {
            Http.sendError(ex, 400, "bad path");
            return;
        }
        String ext = path.lastIndexOf('.') >= 0 ? path.substring(path.lastIndexOf('.') + 1).toLowerCase() : "";
        String contentType = MIME.getOrDefault(ext, "application/octet-stream");

        // 1) Try the filesystem (dev mode, running from the project source tree).
        Path file = Path.of("static").resolve(path.substring(1)).normalize();
        if (Files.isRegularFile(file)) {
            byte[] bytes = Files.readAllBytes(file);
            send(ex, contentType, bytes);
            return;
        }
        // 2) Fall back to resources inside the jar (deployed mode).
        String resource = "/static" + path;
        try (java.io.InputStream in = Main.class.getResourceAsStream(resource)) {
            if (in == null) {
                Http.sendError(ex, 404, "not found");
                return;
            }
            byte[] bytes = in.readAllBytes();
            send(ex, contentType, bytes);
        }
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, String contentType, byte[] bytes) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(200, bytes.length);
        try (var os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String env(String key, String def) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? def : v;
    }

    private static int envInt(String key, int def) {
        String v = System.getenv(key);
        if (v == null || v.isBlank()) return def;
        try { return Integer.parseInt(v); } catch (NumberFormatException e) { return def; }
    }
}
