package it;

import com.sun.net.httpserver.HttpServer;
import it.http.ApiHandler;
import it.http.ClasspathStaticHandler;
import it.repository.Repository;
import it.service.Service;

import java.net.InetSocketAddress;
import java.sql.Connection;
import java.sql.DriverManager;

/** Entry point: starts the HTTP server and the SQLite database. */
public final class Main {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(env("PORT", "8080"));
        String dbFile = env("DB", "issue-tracker.db");

        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile);
        conn.setAutoCommit(true);
        Repository.createSchema(conn);

        Repository repo = new Repository(conn);
        Service service = new Service(repo);
        ApiHandler api = new ApiHandler(service);
        ClasspathStaticHandler staticHandler = new ClasspathStaticHandler();

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api", api::handle);
        server.createContext("/", staticHandler::handle);
        server.setExecutor(null);
        server.start();

        System.out.println("Issue tracker listening on http://localhost:" + port
                + "  (db: " + dbFile + ")");
    }

    private static String env(String key, String def) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? def : v;
    }
}
