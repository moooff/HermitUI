import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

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
import java.sql.SQLException;
import java.sql.Statement;

/**
 * A tiny todo web app: JDK-only HTTP server + SQLite (JDBC) + Vue 3 frontend.
 *
 * API:
 *   GET    /api/todos        -> JSON array of todos
 *   GET    /api/todos/{id}   -> one todo, 404 if missing, 400 if bad id
 *   POST   /api/todos        -> create from {"title": "..."}, 201, 400 if no title
 *   PUT    /api/todos/{id}   -> toggle done, 200, 404 if missing, 400 if bad id
 *   DELETE /api/todos/{id}   -> delete, 200, 404 if missing, 400 if bad id
 *
 * Static:
 *   GET /                    -> static/index.html
 *   GET /vue.global.prod.js  -> static/vue.global.prod.js
 */
public class TodoApp {

    private static final String DB_PATH = "todos.db";
    private static final Path STATIC_DIR = Path.of("static");
    private static Connection conn;

    public static void main(String[] args) throws Exception {
        Class.forName("org.sqlite.JDBC");
        conn = DriverManager.getConnection("jdbc:sqlite:" + DB_PATH);
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS todos ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "title TEXT NOT NULL, "
                    + "done INTEGER NOT NULL DEFAULT 0)");
        }
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/todos", TodoApp::handleTodos);
        server.createContext("/", TodoApp::handleStatic);
        server.start();
        System.out.println("Todo server listening on http://localhost:" + port);
    }

    // --------------------------------------------------------------- API

    private static void handleTodos(HttpExchange ex) {
        try {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            String idPart = path.startsWith("/api/todos/")
                    ? path.substring("/api/todos/".length()) : null;
            int id = -1;
            if (idPart != null) {
                try {
                    id = Integer.parseInt(idPart);
                } catch (NumberFormatException ignored) {
                }
            }
            switch (method) {
                case "GET" -> {
                    if (idPart == null) {
                        sendJson(ex, 200, listJson());
                    } else if (id < 0) {
                        sendJson(ex, 400, "{\"error\":\"invalid id\"}");
                    } else {
                        String json = oneJson(id);
                        if (json == null) {
                            sendJson(ex, 404, "{\"error\":\"not found\"}");
                        } else {
                            sendJson(ex, 200, json);
                        }
                    }
                }
                case "POST" -> {
                    String body = new String(ex.getRequestBody().readAllBytes(),
                            StandardCharsets.UTF_8);
                    String title = extractTitle(body);
                    if (title == null || title.isBlank()) {
                        sendJson(ex, 400, "{\"error\":\"title is required\"}");
                        return;
                    }
                    int newId;
                    synchronized (conn) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO todos (title, done) VALUES (?, 0)",
                                Statement.RETURN_GENERATED_KEYS)) {
                            ps.setString(1, title);
                            ps.executeUpdate();
                            try (ResultSet keys = ps.getGeneratedKeys()) {
                                keys.next();
                                newId = keys.getInt(1);
                            }
                        }
                    }
                    sendJson(ex, 201, "{\"id\":" + newId
                            + ",\"title\":\"" + jsonEscape(title)
                            + "\",\"done\":false}");
                }
                case "PUT" -> {
                    if (id < 0) {
                        sendJson(ex, 400, "{\"error\":\"invalid id\"}");
                        return;
                    }
                    String json;
                    synchronized (conn) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE todos SET done = 1 - done WHERE id = ?")) {
                            ps.setInt(1, id);
                            if (ps.executeUpdate() == 0) {
                                sendJson(ex, 404, "{\"error\":\"not found\"}");
                                return;
                            }
                        }
                        json = oneJson(id);
                    }
                    sendJson(ex, 200, json);
                }
                case "DELETE" -> {
                    if (id < 0) {
                        sendJson(ex, 400, "{\"error\":\"invalid id\"}");
                        return;
                    }
                    synchronized (conn) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "DELETE FROM todos WHERE id = ?")) {
                            ps.setInt(1, id);
                            if (ps.executeUpdate() == 0) {
                                sendJson(ex, 404, "{\"error\":\"not found\"}");
                                return;
                            }
                        }
                    }
                    sendJson(ex, 200, "{\"deleted\":true,\"id\":" + id + "}");
                }
                default -> sendJson(ex, 405, "{\"error\":\"method not allowed\"}");
            }
        } catch (SQLException e) {
            sendError(ex, 500, "database error");
        } catch (IOException e) {
            sendError(ex, 500, "internal error");
        }
    }

    private static String listJson() throws SQLException {
        synchronized (conn) {
            StringBuilder sb = new StringBuilder("[");
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT id, title, done FROM todos ORDER BY id")) {
                boolean first = true;
                while (rs.next()) {
                    if (!first) {
                        sb.append(',');
                    }
                    first = false;
                    appendTodo(sb, rs);
                }
            }
            return sb.append(']').toString();
        }
    }

    private static String oneJson(int id) throws SQLException {
        synchronized (conn) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, title, done FROM todos WHERE id = ?")) {
                ps.setInt(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return null;
                    }
                    StringBuilder sb = new StringBuilder();
                    appendTodo(sb, rs);
                    return sb.toString();
                }
            }
        }
    }

    private static void appendTodo(StringBuilder sb, ResultSet rs) throws SQLException {
        sb.append("{\"id\":").append(rs.getInt("id"))
                .append(",\"title\":\"").append(jsonEscape(rs.getString("title")))
                .append("\",\"done\":")
                .append(rs.getBoolean("done") ? "true" : "false")
                .append('}');
    }

    // ---------------------------------------------------------- static

    private static void handleStatic(HttpExchange ex) {
        try {
            String path = ex.getRequestURI().getPath();
            if (path.equals("/") || path.equals("/index.html")) {
                sendFile(ex, STATIC_DIR.resolve("index.html"),
                        "text/html; charset=utf-8");
            } else if (path.equals("/vue.global.prod.js")) {
                sendFile(ex, STATIC_DIR.resolve("vue.global.prod.js"),
                        "application/javascript; charset=utf-8");
            } else {
                sendJson(ex, 404, "{\"error\":\"not found\"}");
            }
        } catch (IOException e) {
            try {
                sendJson(ex, 500, "{\"error\":\"internal error\"}");
            } catch (IOException ignored) {
            }
        }
    }

    private static void sendError(HttpExchange ex, int status, String message) {
        try {
            sendJson(ex, status, "{\"error\":\"" + message + "\"}");
        } catch (IOException ignored) {
        }
    }

    private static void sendFile(HttpExchange ex, Path file, String contentType)
            throws IOException {
        if (!Files.isRegularFile(file)) {
            sendJson(ex, 404, "{\"error\":\"not found\"}");
            return;
        }
        byte[] bytes = Files.readAllBytes(file);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sendJson(HttpExchange ex, int status, String json)
            throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    // ---------------------------------------------------------- JSON

    /** Escape a string for embedding in a JSON string literal. */
    private static String jsonEscape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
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

    /**
     * Minimal JSON parsing: pull the value of the "title" key out of the
     * request body. Returns null if the key is missing or not a string.
     */
    private static String extractTitle(String body) {
        int i = body.indexOf("\"title\"");
        if (i < 0) {
            return null;
        }
        i = body.indexOf(':', i);
        if (i < 0) {
            return null;
        }
        i++;
        while (i < body.length() && Character.isWhitespace(body.charAt(i))) {
            i++;
        }
        if (i >= body.length() || body.charAt(i) != '"') {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        i++;
        while (i < body.length()) {
            char c = body.charAt(i++);
            if (c == '"') {
                break;
            }
            if (c == '\\' && i < body.length()) {
                char e = body.charAt(i++);
                switch (e) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        if (i + 4 <= body.length()) {
                            try {
                                sb.append((char) Integer.parseInt(
                                        body.substring(i, i + 4), 16));
                                i += 4;
                            } catch (NumberFormatException bad) {
                                sb.append('\\').append('u');
                            }
                        } else {
                            sb.append('\\').append('u');
                        }
                    }
                    default -> sb.append('\\').append(e);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
