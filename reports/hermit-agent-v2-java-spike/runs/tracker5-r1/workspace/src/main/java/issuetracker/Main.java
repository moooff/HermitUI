package issuetracker;

import com.sun.net.httpserver.HttpServer;
import issuetracker.http.ApiHandler;
import issuetracker.http.StaticHandler;
import issuetracker.repository.Repository;
import issuetracker.service.Service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;

/**
 * Entry point.
 *
 * Configuration via environment variables:
 *   PORT        - HTTP port (default 8080)
 *   DB_FILE     - path to the SQLite database file (default issue-tracker.db)
 *
 * The SQLite driver and the frontend are bundled inside the jar.
 */
public class Main {
    public static void main(String[] args) throws Exception {
        int port = envInt("PORT", 8080);
        String dbFile = env("DB_FILE", "issue-tracker.db");

        // Make sure the database directory exists.
        Path dbPath = Path.of(dbFile);
        if (dbPath.getParent() != null) Files.createDirectories(dbPath.getParent());

        // The SQLite driver is loaded from the bundled jar.
        Class.forName("org.sqlite.JDBC");
        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile);
        conn.createStatement().execute("PRAGMA foreign_keys = ON");

        Repository repo = new Repository(conn);
        repo.createSchema();
        Service service = new Service(repo);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api", new ApiHandler(service));
        server.createContext("/", new StaticHandler());
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
        server.start();

        System.out.println("Issue tracker running on http://localhost:" + port + " (db: " + dbFile + ")");
    }

    private static String env(String name, String def) {
        String v = System.getenv(name);
        return (v == null || v.isBlank()) ? def : v;
    }

    private static int envInt(String name, int def) {
        String v = env(name, String.valueOf(def));
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
