package tracker;

import com.sun.net.httpserver.HttpServer;
import tracker.http.ApiHandler;
import tracker.repository.CommentRepository;
import tracker.repository.Db;
import tracker.repository.IssueRepository;
import tracker.repository.ProjectRepository;
import tracker.service.CommentService;
import tracker.service.IssueService;
import tracker.service.ProjectService;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.jar.JarFile;

public final class Main {
    public static void main(String[] args) throws Exception {
        int port = envInt("PORT", 8080);
        String dbPath = env("DB_PATH", "tracker.db");
        Path staticDir = resolveStaticDir();

        Db db = new Db(dbPath);
        ProjectService projectService = new ProjectService(new ProjectRepository(db));
        IssueService issueService = new IssueService(new IssueRepository(db), projectService);
        CommentService commentService = new CommentService(new CommentRepository(db), issueService);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", new ApiHandler(projectService, issueService, commentService, staticDir));
        server.start();
        System.out.println("Issue tracker listening on http://localhost:" + port
                + " (db: " + dbPath + ", static: " + staticDir.toAbsolutePath() + ")");

        // Close the database cleanly on shutdown.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            try {
                db.close();
            } catch (Exception ignored) {
            }
        }));

        // Keep the process alive so the server keeps serving requests.
        Thread.currentThread().join();
    }

    /**
     * Frontend location: use STATIC_DIR if it exists, otherwise extract the
     * bundled static/ folder from this jar into a temp directory.
     */
    private static Path resolveStaticDir() throws Exception {
        String env = System.getenv("STATIC_DIR");
        if (env != null && !env.isBlank() && Files.isDirectory(Path.of(env))) {
            return Path.of(env);
        }
        Path dir = Path.of("static");
        if (Files.isDirectory(dir)) {
            return dir;
        }
        // Extract from the jar we are running from.
        Path jar = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path tmp = Files.createTempDirectory("issue-tracker-static");
        try (JarFile jf = new JarFile(jar.toFile())) {
            Enumeration<java.util.jar.JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                java.util.jar.JarEntry e = entries.nextElement();
                String name = e.getName();
                if (name.startsWith("static/") && !name.endsWith("/")) {
                    Path out = tmp.resolve(name.substring("static/".length()));
                    Files.createDirectories(out.getParent());
                    try (var in = jf.getInputStream(e)) {
                        Files.copy(in, out);
                    }
                }
            }
        }
        return tmp;
    }

    private static String env(String name, String def) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? def : v;
    }

    private static int envInt(String name, int def) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
