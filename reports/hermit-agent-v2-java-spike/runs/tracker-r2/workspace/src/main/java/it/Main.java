package it;

import com.sun.net.httpserver.HttpServer;
import it.http.ApiHandler;
import it.http.StaticHandler;
import it.repository.Db;
import it.service.Service;

import java.net.InetSocketAddress;
import java.nio.file.Path;

/** Entry point. Port and database file come from the environment. */
public final class Main {

    public static void main(String[] args) throws Exception {
        int port = envInt("PORT", 8080);
        String dbFile = env("DB_FILE", "issue-tracker.db");
        Path webRoot = Path.of(env("WEB_ROOT", "static"));

        Db db = new Db(dbFile);
        db.createSchema();
        Service service = new Service(db);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api", new ApiHandler(service));
        server.createContext("/", new StaticHandler(webRoot));
        server.setExecutor(null);
        server.start();

        System.out.println("issue-tracker listening on http://localhost:" + port
                + " (db: " + dbFile + ")");

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            try {
                db.close();
            } catch (Exception ignored) {
            }
        }));
    }

    private static String env(String name, String def) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? def : v;
    }

    private static int envInt(String name, int def) {
        try {
            return Integer.parseInt(env(name, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
