package issue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;

import issue.http.ApiHandler;
import issue.http.Router;
import issue.repository.Database;
import issue.service.CommentService;
import issue.service.IssueService;
import issue.service.ProjectService;

/**
 * Entry point: {@code java -jar issue-tracker.jar}.
 *
 * <p>Settings come from the environment, so the same jar can be deployed anywhere:</p>
 * <table border="1">
 *   <tr><th>variable</th><th>meaning</th><th>default</th></tr>
 *   <tr><td>PORT</td><td>HTTP port to listen on</td><td>8080</td></tr>
 *   <tr><td>HOST</td><td>address to bind</td><td>0.0.0.0</td></tr>
 *   <tr><td>DB_PATH</td><td>SQLite database file</td><td>issue-tracker.db next to the jar</td></tr>
 *   <tr><td>STATIC_DIR</td><td>folder with index.html and vue.global.prod.js</td><td>static/ next to the jar</td></tr>
 * </table>
 *
 * <p>The database schema is created on startup, so a fresh file simply works.</p>
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        int port = intEnv("PORT", 8080);
        String host = env("HOST", "0.0.0.0");
        Path dbPath = Path.of(env("DB_PATH", appDir().resolve("issue-tracker.db").toString()));
        Path staticDir = Path.of(env("STATIC_DIR", appDir().resolve("static").toString()));

        if (dbPath.getParent() != null) {
            Files.createDirectories(dbPath.getParent());
        }

        Database db = new Database(dbPath.toString());
        ProjectService projects = new ProjectService(db);
        IssueService issues = new IssueService(db);
        CommentService comments = new CommentService(db);
        Router router = new Router(new ApiHandler(issues, projects, comments), staticDir);

        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/", router::handle);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        server.setExecutor(pool);
        server.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            pool.shutdown();
            try {
                db.close();
            } catch (Exception ignored) {
                // best effort on shutdown
            }
        }));

        System.out.printf("issue-tracker listening on http://%s:%d (database %s, static %s)%n",
                host, port, dbPath.toAbsolutePath(), staticDir.toAbsolutePath());

        // keep the main thread alive until the process is signalled
        Thread.currentThread().join();
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static int intEnv(String key, int fallback) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            System.err.println("WARNING: " + key + "=\"" + value + "\" is not a number, using " + fallback);
            return fallback;
        }
    }

    /** Directory of the running jar (or the classes folder when run from a build). */
    private static Path appDir() {
        try {
            var codeSource = Main.class.getProtectionDomain().getCodeSource();
            if (codeSource != null && codeSource.getLocation() != null) {
                return Path.of(codeSource.getLocation().toURI()).toAbsolutePath().getParent();
            }
        } catch (Exception ignored) {
            // fall through to the working directory
        }
        return Path.of("").toAbsolutePath();
    }

    /** Stops a thread pool cleanly; used by tests and shutdown paths. */
    static void awaitTermination(ExecutorService pool) {
        try {
            pool.shutdown();
            if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static {
        // fail fast with a clear message when the driver is missing
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("SQLite JDBC driver is missing from the classpath", e);
        }
    }

    private Main() {
    }

    /** Closes resources quietly. */
    static void closeQuietly(AutoCloseable c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (Exception ignored) {
            // ignore
        }
    }
}
