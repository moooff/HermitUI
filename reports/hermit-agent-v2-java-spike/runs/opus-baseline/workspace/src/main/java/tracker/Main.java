package tracker;

import com.sun.net.httpserver.HttpServer;
import tracker.http.ApiHandler;
import tracker.http.StaticHandler;
import tracker.repository.Database;
import tracker.service.TrackerService;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.Executors;

/** Starts the tracker. Environment: PORT (default 8080), DB_PATH (default tracker.db), BIND (default 0.0.0.0). */
public final class Main {
    public static void main(String[] args) throws IOException {
        int port = port(System.getenv().getOrDefault("PORT", "8080"));
        String dbPath = System.getenv().getOrDefault("DB_PATH", "tracker.db");
        String bind = System.getenv().getOrDefault("BIND", "0.0.0.0");

        Database db = new Database(dbPath);
        TrackerService service = new TrackerService(db);

        HttpServer server = HttpServer.create(new InetSocketAddress(bind, port), 0);
        server.createContext("/api/", new ApiHandler(service));
        server.createContext("/", new StaticHandler());
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            db.close();
        }));
        System.out.println("Issue tracker on http://localhost:" + server.getAddress().getPort()
                + "/ (database " + Path.of(dbPath).toAbsolutePath() + ")");
    }

    private static int port(String s) {
        try {
            int p = Integer.parseInt(s.trim());
            if (p >= 0 && p <= 65535) return p;
        } catch (NumberFormatException ignored) { }
        System.err.println("PORT must be a number from 0 to 65535, not '" + s + "'");
        System.exit(2);
        return -1;
    }
}
