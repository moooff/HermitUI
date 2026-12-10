import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * Tiny todo server: JDK HttpServer + SQLite JDBC, no frameworks.
 * REST API:
 *   GET    /api/todos        list todos
 *   POST   /api/todos        create todo (JSON body {"title": "..."})
 *   PUT    /api/todos/{id}   toggle done
 *   DELETE /api/todos/{id}   delete todo
 * Static files are served from ./static (index.html at "/").
 */
public class TodoServer {

    private static final String DB_FILE = "todos.db";
    private static Connection conn;

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;

        conn = DriverManager.getConnection("jdbc:sqlite:" + DB_FILE);
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS todos ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "title TEXT NOT NULL, "
                    + "done INTEGER NOT NULL DEFAULT 0)");
        }

        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/todos", TodoServer::handleTodos);
        server.createContext("/", TodoServer::handleStatic);
        server.start();
        System.out.println("Todo server listening on http://localhost:" + port);
    }

    // ---------------- API ----------------

    private static void handleTodos(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            String rest = path.substring("/api/todos".length());
            String idPart = (rest.startsWith("/") && rest.length() > 1)
                    ? rest.substring(1) : null;

            if (idPart != null && !idPart.matches("\\d+")) {
                sendJson(ex, 404, "{\"error\":\"not found\"}");
                return;
            }

            if (idPart == null) {
                if (method.equals("GET")) { list(ex); return; }
                if (method.equals("POST")) { create(ex); return; }
            } else {
                int id = Integer.parseInt(idPart);
                if (method.equals("PUT")) { toggle(ex, id); return; }
                if (method.equals("DELETE")) { remove(ex, id); return; }
            }
            sendJson(ex, 405, "{\"error\":\"method not allowed\"}");
        } catch (Exception e) {
            sendJson(ex, 500, "{\"error\":\"" + jsonStr(String.valueOf(e.getMessage())) + "\"}");
        }
    }

    private static void list(HttpExchange ex) throws Exception {
        StringBuilder sb = new StringBuilder("[");
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, title, done FROM todos ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            boolean first = true;
            while (rs.next()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(todoJson(rs.getInt("id"), rs.getString("title"),
                        rs.getInt("done") == 1));
            }
        }
        sendJson(ex, 200, sb.append(']').toString());
    }

    private static void create(HttpExchange ex) throws Exception {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String title = extractJsonString(body, "title");
        if (title == null || title.isEmpty()) {
            sendJson(ex, 400, "{\"error\":\"title is required\"}");
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO todos (title, done) VALUES (?, 0)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, title);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                sendJson(ex, 201, todoJson(keys.getInt(1), title, false));
            }
        }
    }

    private static void toggle(HttpExchange ex, int id) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE todos SET done = 1 - done WHERE id = ?")) {
            ps.setInt(1, id);
            if (ps.executeUpdate() == 0) {
                sendJson(ex, 404, "{\"error\":\"not found\"}");
                return;
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT title, done FROM todos WHERE id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    sendJson(ex, 200, todoJson(id, rs.getString("title"),
                            rs.getInt("done") == 1));
                    return;
                }
            }
        }
        sendJson(ex, 404, "{\"error\":\"not found\"}");
    }

    private static void remove(HttpExchange ex, int id) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM todos WHERE id = ?")) {
            ps.setInt(1, id);
            if (ps.executeUpdate() == 0) {
                sendJson(ex, 404, "{\"error\":\"not found\"}");
                return;
            }
        }
        ex.sendResponseHeaders(204, -1);
        ex.close();
    }

    // ---------------- static files ----------------

    private static void handleStatic(HttpExchange ex) throws IOException {
        if (!"GET".equals(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"method not allowed\"}");
            return;
        }
        String path = ex.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        Path staticDir = Path.of("static").normalize();
        Path file = staticDir.resolve(path.substring(1)).normalize();
        if (!file.startsWith(staticDir) || !Files.isRegularFile(file)) {
            sendJson(ex, 404, "{\"error\":\"not found\"}");
            return;
        }
        byte[] data = Files.readAllBytes(file);
        String name = file.getFileName().toString();
        String type = name.endsWith(".html") ? "text/html; charset=utf-8"
                : name.endsWith(".js") ? "text/javascript; charset=utf-8"
                : name.endsWith(".css") ? "text/css; charset=utf-8"
                : "application/octet-stream";
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(200, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
        ex.close();
    }

    // ---------------- small JSON helpers (no framework) ----------------

    private static String todoJson(int id, String title, boolean done) {
        return "{\"id\":" + id + ",\"title\":" + jsonStr(title)
                + ",\"done\":" + (done ? "true" : "false") + "}";
    }

    private static String jsonStr(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    /** Extracts the string value of "key" from a flat JSON object. */
    private static String extractJsonString(String json, String key) {
        int k = json.indexOf("\"" + key + "\"");
        if (k < 0) return null;
        int i = json.indexOf(':', k);
        if (i < 0) return null;
        int start = json.indexOf('"', i + 1);
        if (start < 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int j = start + 1; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '\\' && j + 1 < json.length()) {
                char n = json.charAt(++j);
                switch (n) {
                    case '"':  sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case 'n':  sb.append('\n'); break;
                    case 'r':  sb.append('\r'); break;
                    case 't':  sb.append('\t'); break;
                    default:   sb.append(n);
                }
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        return null;
    }

    private static void sendJson(HttpExchange ex, int status, String body)
            throws IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, data.length == 0 ? -1 : data.length);
        if (data.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(data);
            }
        }
        ex.close();
    }
}
