package issuetracker;

import com.sun.net.httpserver.HttpServer;
import issuetracker.http.ApiRouter;
import issuetracker.http.StaticHandler;
import issuetracker.repository.CommentRepository;
import issuetracker.repository.Database;
import issuetracker.repository.IssueRepository;
import issuetracker.repository.ProjectRepository;
import issuetracker.service.CommentService;
import issuetracker.service.IssueService;
import issuetracker.service.ProjectService;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import java.util.stream.Stream;

public class Main {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(env("PORT", "8080"));
        String dbFile = env("DB_FILE", "issue-tracker.db");

        Database db = new Database("jdbc:sqlite:" + dbFile);
        ProjectRepository projectRepo = new ProjectRepository(db);
        IssueRepository issueRepo = new IssueRepository(db);
        CommentRepository commentRepo = new CommentRepository(db);

        ProjectService projectService = new ProjectService(projectRepo);
        IssueService issueService = new IssueService(issueRepo, projectRepo);
        CommentService commentService = new CommentService(commentRepo, issueRepo);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api", ApiRouter.handler(projectService, issueService, commentService));
        server.createContext("/", new StaticHandler(staticRoot()));
        server.start();
        System.out.println("issue-tracker listening on http://localhost:" + port
            + " (database: " + dbFile + ")");
    }

    /** The static/ directory next to the jar, or the copy bundled inside the jar. */
    static Path staticRoot() throws Exception {
        Path dir = Path.of("static");
        if (Files.isDirectory(dir) && Files.exists(dir.resolve("index.html"))) {
            return dir;
        }
        File jarFile = new File(
            Main.class.getProtectionDomain().getCodeSource().getLocation().getPath());
        if (jarFile.isFile() && jarFile.getName().endsWith(".jar")) {
            // the frontend sits at the root of the jar (index.html, vue.global.prod.js)
            Path tmp = Path.of(System.getProperty("java.io.tmpdir"), "issue-tracker-static");
            Files.createDirectories(tmp);
            try (Stream<Path> old = Files.list(tmp)) {
                old.forEach(p -> { try { Files.delete(p); } catch (IOException ignored) { } });
            }
            try (JarFile jar = new JarFile(jarFile)) {
                for (var entry : jar.stream()
                        .filter(e -> !e.isDirectory()
                                && !e.getName().contains("/")
                                && !e.getName().endsWith(".class"))
                        .toList()) {
                    Path out = tmp.resolve(entry.getName());
                    try (var in = jar.getInputStream(entry); var out2 = Files.newOutputStream(out)) {
                        in.transferTo(out2);
                    }
                }
            }
            return tmp;
        }
        return dir;
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? fallback : v;
    }
}
