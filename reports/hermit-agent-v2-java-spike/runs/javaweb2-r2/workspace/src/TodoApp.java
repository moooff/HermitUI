import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * A small todo web app: JDK-only HTTP server (com.sun.net.httpserver),
 * SQLite storage via JDBC, static frontend served from ./static.
 *
 * Endpoints:
 *   GET    /api/todos        -> list all todos
 *   POST   /api/todos        -> create todo (JSON body: {"title": "..."})
 *   PUT    /api/todos/{id}   -> toggle done
 *   DELETE /api/todos/{id}   -> delete
 *   /      -> static/index.html, plus other files from ./static
 */
public class TodoApp {

    static final Path ROOT = Paths.get("").toAbsolutePath();
    static final String DB_URL = "jdbc:sqlite:" + ROOT.resolve("todos.db");
    static final Path STATIC_DIR = ROOT.resolve("static").toAbsolutePath().normalize();

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        Class.forName("org.sqlite.JDBC");
        try (Connection c = open();
             Statement st = c.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS todos ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "title TEXT NOT NULL, "
                    + "done INTEGER NOT NULL DEFAULT 0)");
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/todos", TodoApp::handleTodos);
        server.createContext("/api/todos/", TodoApp::handleTodoItem);
        server.createContext("/", TodoApp::handleStatic);
        server.start();
        System.out.println("Todo server listening on http://localhost:" + port);
    }

    // ---------- request handling ----------

    static void handleTodos(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            if (method.equals("GET")) {
                list(ex);
            } else if (method.equals("POST")) {
                create(ex);
            } else {
                sendError(ex, 405, "method not allowed");
            }
        } catch (Exception e) {
            sendError(ex, 500, "internal error");
        }
    }

    static void handleTodoItem(HttpExchange ex) throws IOException {
        try {
            String tail = ex.getRequestURI().getPath().substring("/api/todos/".length());
            int id;
            try {
                id = Integer.parseInt(tail);
            } catch (NumberFormatException e) {
                sendError(ex, 404, "not found");
                return;
            }
            String method = ex.getRequestMethod();
            if (method.equals("PUT")) {
                toggle(ex, id);
            } else if (method.equals("DELETE")) {
                delete(ex, id);
            } else {
                sendError(ex, 405, "method not allowed");
            }
        } catch (Exception e) {
            sendError(ex, 500, "internal error");
        }
    }

    static void handleStatic(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            if (path.equals("/")) {
                path = "/index.html";
            }
            Path file = STATIC_DIR.resolve(path.substring(1)).normalize();
            if (!file.startsWith(STATIC_DIR) || !Files.isRegularFile(file)) {
                sendError(ex, 404, "not found");
                return;
            }
            byte[] data = Files.readAllBytes(file);
            String name = file.getFileName().toString();
            String type = name.endsWith(".html") ? "text/html; charset=utf-8"
                    : name.endsWith(".js") ? "application/javascript; charset=utf-8"
                    : name.endsWith(".css") ? "text/css; charset=utf-8"
                    : "application/octet-stream";
            send(ex, 200, new String(data, StandardCharsets.UTF_8), type);
        } catch (Exception e) {
            sendError(ex, 500, "internal error");
        }
    }

    // ---------- endpoint implementations ----------

    static void list(HttpExchange ex) throws Exception {
        try (Connection c = open();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, title, done FROM todos ORDER BY id")) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            while (rs.next()) {
                if (!first) {
                    sb.append(",");
                }
                first = false;
                sb.append(todoJson(rs.getInt("id"), rs.getString("title"), rs.getInt("done") == 1));
            }
            sb.append("]");
            sendJson(ex, 200, sb.toString());
        }
    }

    static void create(HttpExchange ex) throws Exception {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String title = extractTitle(body);
        if (title == null || title.isBlank()) {
            sendError(ex, 400, "title is required");
            return;
        }
        try (Connection c = open();
             PreparedStatement st = c.prepareStatement(
                     "INSERT INTO todos (title, done) VALUES (?, 0)",
                     Statement.RETURN_GENERATED_KEYS)) {
            st.setString(1, title);
            st.executeUpdate();
            try (ResultSet keys = st.getGeneratedKeys()) {
                keys.next();
                int id = keys.getInt(1);
                sendJson(ex, 201, todoJson(id, title, false));
            }
        }
    }

    static void toggle(HttpExchange ex, int id) throws Exception {
        try (Connection c = open();
             PreparedStatement st = c.prepareStatement("UPDATE todos SET done = 1 - done WHERE id = ?")) {
            st.setInt(1, id);
            if (st.executeUpdate() == 0) {
                sendError(ex, 404, "not found");
                return;
            }
        }
        sendTodo(ex, id);
    }

    static void delete(HttpExchange ex, int id) throws Exception {
        try (Connection c = open();
             PreparedStatement st = c.prepareStatement("DELETE FROM todos WHERE id = ?")) {
            st.setInt(1, id);
            if (st.executeUpdate() == 0) {
                sendError(ex, 404, "not found");
                return;
            }
        }
        send(ex, 204, "", null);
    }

    static void sendTodo(HttpExchange ex, int id) throws Exception {
        try (Connection c = open();
             PreparedStatement st = c.prepareStatement("SELECT id, title, done FROM todos WHERE id = ?")) {
            st.setInt(1, id);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) {
                    sendJson(ex, 200, todoJson(rs.getInt("id"), rs.getString("title"), rs.getInt("done") == 1));
                } else {
                    sendError(ex, 404, "not found");
                }
            }
        }
    }

    // ---------- helpers ----------

    static Connection open() throws Exception {
        return DriverManager.getConnection(DB_URL);
    }

    static void send(HttpExchange ex, int status, String body, String contentType) throws IOException {
        if (contentType != null) {
            ex.getResponseHeaders().set("Content-Type", contentType);
        }
        byte[] data = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, data.length == 0 ? -1 : data.length);
        if (data.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(data);
            }
        } else {
            ex.close();
        }
    }

    static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        send(ex, status, json, "application/json; charset=utf-8");
    }

    static void sendError(HttpExchange ex, int status, String message) throws IOException {
        sendJson(ex, status, "{\"error\":\"" + jsonEscape(message) + "\"}");
    }

    static String todoJson(int id, String title, boolean done) {
        return "{\"id\":" + id + ",\"title\":\"" + jsonEscape(title) + "\",\"done\":" + (done ? "true" : "false") + "}";
    }

    /** Minimal JSON string extraction for the {"title": "..."} request body. */
    static String extractTitle(String json) {
        int i = json.indexOf("\"title\"");
        if (i < 0) {
            return null;
        }
        i = json.indexOf(':', i);
        if (i < 0) {
            return null;
        }
        i++;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        if (i >= json.length() || json.charAt(i) != '"') {
            return null;
        }
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i++);
            if (c == '\\' && i < json.length()) {
                char e = json.charAt(i++);
                switch (e) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        if (i + 4 <= json.length()) {
                            sb.append((char) Integer.parseInt(json.substring(i, i + 4), 16));
                            i += 4;
                        }
                    }
                    default -> sb.append(e);
                }
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        return null;
    }

    static String jsonEscape(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
