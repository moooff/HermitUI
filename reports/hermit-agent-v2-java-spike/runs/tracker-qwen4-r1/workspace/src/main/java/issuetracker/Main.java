package issuetracker;

import com.sun.net.httpserver.HttpServer;
import issuetracker.http.ApiHandler;
import issuetracker.http.StaticHandler;
import issuetracker.repository.*;
import issuetracker.service.IssueService;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.Executors;

/** Entry point: java -jar issue-tracker.jar */
public class Main {
    public static void main(String[] args) throws Exception {
        int port = intEnv("PORT", 8080);
        String dbFile = env("DB_FILE", "issuetracker.db");

        Database db = new Database(dbFile);
        db.initSchema();

        IssueService service = new IssueService(
                new ProjectRepository(db), new IssueRepository(db), new CommentRepository(db));

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/", new ApiHandler(service));
        server.createContext("/", new StaticHandler("/static", staticDirFromDisk()));
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();

        System.out.println("Issue tracker listening on http://0.0.0.0:" + port);
        System.out.println("Database: " + Path.of(dbFile).toAbsolutePath());
    }

    /** Frontend from disk when running unpackaged (next to the jar or from src), else null (use jar resources). */
    private static Path staticDirFromDisk() {
        Path fromJar = null;
        try {
            String cp = System.getProperty("java.class.path");
            for (String entry : cp.split(java.io.File.pathSeparator)) {
                Path p = Path.of(entry).resolve("static");
                if (java.nio.file.Files.isDirectory(p)) return p;
            }
        } catch (Exception ignored) {}
        Path dev = Path.of("static");
        if (java.nio.file.Files.isDirectory(dev)) return dev;
        return null;
    }

    static String env(String name, String def) {
        String v = System.getenv(name);
        return (v == null || v.isBlank()) ? def : v;
    }

    static int intEnv(String name, int def) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) return def;
        try { return Integer.parseInt(v.trim()); }
        catch (NumberFormatException e) {
            System.err.println("Invalid " + name + "='" + v + "', using " + def);
            return def;
        }
    }
}
