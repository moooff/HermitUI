package shop;

import com.sun.net.httpserver.HttpServer;
import shop.auth.SessionManager;
import shop.http.App;
import shop.http.Router;
import shop.repository.Db;
import shop.repository.OrderRepository;
import shop.repository.ProductRepository;
import shop.repository.UserRepository;
import shop.service.AuthService;
import shop.service.OrderService;
import shop.service.ProductService;
import shop.service.UserService;

import java.net.InetSocketAddress;
import java.sql.SQLException;

public class Main {
    public static void main(String[] args) throws Exception {
        int port = envInt("PORT", 8080);
        String dbFile = env("DB_FILE", "shop.db");
        String adminPassword = env("ADMIN_PASSWORD", "admin");

        Db db = new Db(dbFile);
        UserRepository userRepo = new UserRepository(db);
        ProductRepository productRepo = new ProductRepository(db);
        OrderRepository orderRepo = new OrderRepository(db);

        SessionManager sessions = new SessionManager();
        AuthService authService = new AuthService(userRepo, sessions);
        ProductService productService = new ProductService(productRepo);
        OrderService orderService = new OrderService(orderRepo, productRepo);
        UserService userService = new UserService(userRepo);

        authService.bootstrapAdmin(adminPassword);

        App app = new App(sessions, authService, productService, orderService, userService);
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", new Router(app));
        server.start();
        System.out.println("shop running on http://localhost:" + port + " (db: " + dbFile + ")");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            db.close();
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
