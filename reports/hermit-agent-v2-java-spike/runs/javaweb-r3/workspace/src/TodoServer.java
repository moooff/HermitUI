import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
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
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;

public class TodoServer {

    static final String DB_URL = "jdbc:sqlite:todos.db";
    static final String VUE_JS = "/usr/share/javascript/vue/vue.global.prod.js";
    static final String STATIC_DIR = "static";

    // Minimal JSON writer (todos contain only id, title, done).
    static String toJson(List<Map<String, Object>> todos) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < todos.size(); i++) {
            if (i > 0) sb.append(",");
            Map<String, Object> t = todos.get(i);
            sb.append("{\"id\":").append(t.get("id"))
              .append(",\"title\":").append(jsonString((String) t.get("title")))
              .append(",\"done\":").append(t.get("done")).append("}");
        }
        return sb.append("]").toString();
    }

    static String jsonTodo(Map<String, Object> t) {
        return "{\"id\":" + t.get("id") + ",\"title\":" +
               jsonString((String) t.get("title")) + ",\"done\":" + t.get("done") + "}";
    }

    static String jsonString(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append("\"").toString();
    }

    static String extractTitle(String body) {
        // Find the first "title" key and its string value.
        int key = body.indexOf("\"title\"");
        if (key < 0) return null;
        int colon = body.indexOf(':', key);
        if (colon < 0) return null;
        int open = body.indexOf('"', colon + 1);
        if (open < 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = open + 1; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '\\' && i + 1 < body.length()) {
                char n = body.charAt(++i);
                switch (n) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 4 < body.length()) {
                            sb.append((char) Integer.parseInt(body.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                    }
                    default -> sb.append(n);
                }
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        return null;
    }

    static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    static void sendError(HttpExchange ex, int status, String message) throws IOException {
        sendJson(ex, status, "{\"error\":" + jsonString(message) + "}");
    }

    public static void main(String[] args) throws Exception {
        Class.forName("org.sqlite.JDBC");

        // Create schema if needed.
        try (Connection c = DriverManager.getConnection(DB_URL);
             Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS todos (" +
                       "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                       "title TEXT NOT NULL," +
                       "done INTEGER NOT NULL DEFAULT 0)");
        }

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8080), 0);
        server.createContext("/api/todos", TodoServer::handleTodos);
        server.createContext("/", TodoServer::handleStatic);
        server.start();
        System.out.println("Todo server listening on http://127.0.0.1:8080/");
    }

    static void handleTodos(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();

            if (method.equals("GET") && path.equals("/api/todos")) {
                try (Connection c = DriverManager.getConnection(DB_URL);
                     PreparedStatement ps = c.prepareStatement(
                         "SELECT id, title, done FROM todos ORDER BY id");
                     ResultSet rs = ps.executeQuery()) {
                    List<Map<String, Object>> todos = new java.util.ArrayList<>();
                    while (rs.next()) {
                        Map<String, Object> t = new LinkedHashMap<>();
                        t.put("id", rs.getLong("id"));
                        t.put("title", rs.getString("title"));
                        t.put("done", rs.getInt("done") != 0);
                        todos.add(t);
                    }
                    sendJson(ex, 200, toJson(todos));
                }
                return;
            }

            if (method.equals("POST") && path.equals("/api/todos")) {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String title = extractTitle(body);
                if (title == null || title.isBlank()) {
                    sendError(ex, 400, "title is required");
                    return;
                }
                try (Connection c = DriverManager.getConnection(DB_URL);
                     PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO todos (title, done) VALUES (?, 0)")) {
                    ps.setString(1, title);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        keys.next();
                        long id = keys.getLong(1);
                        sendJson(ex, 201, "{\"id\":" + id + ",\"title\":" +
                                jsonString(title) + ",\"done\":false}");
                    }
                }
                return;
            }

            // PUT /api/todos/{id}  (toggle done)  and  DELETE /api/todos/{id}
            java.util.regex.Matcher m = Pattern.compile("^/api/todos/(\\d+)$").matcher(path);
            if (m.matches() && (method.equals("PUT") || method.equals("DELETE"))) {
                long id = Long.parseLong(m.group(1));
                try (Connection c = DriverManager.getConnection(DB_URL)) {
                    if (method.equals("PUT")) {
                        try (PreparedStatement ps = c.prepareStatement(
                                 "UPDATE todos SET done = 1 - done WHERE id = ?")) {
                            ps.setLong(1, id);
                            int n = ps.executeUpdate();
                            if (n == 0) { sendError(ex, 404, "todo not found"); return; }
                        }
                        try (PreparedStatement ps = c.prepareStatement(
                                 "SELECT id, title, done FROM todos WHERE id = ?");
                             ResultSet rs = queryId(ps, id)) {
                            Map<String, Object> t = new LinkedHashMap<>();
                            t.put("id", rs.getLong("id"));
                            t.put("title", rs.getString("title"));
                            t.put("done", rs.getInt("done") != 0);
                            sendJson(ex, 200, jsonTodo(t));
                        }
                    } else {
                        try (PreparedStatement ps = c.prepareStatement(
                                 "DELETE FROM todos WHERE id = ?")) {
                            ps.setLong(1, id);
                            int n = ps.executeUpdate();
                            if (n == 0) { sendError(ex, 404, "todo not found"); return; }
                        }
                        ex.sendResponseHeaders(204, -1);
                        ex.close();
                    }
                }
                return;
            }

            sendError(ex, 404, "not found");
        } catch (Exception e) {
            sendError(ex, 500, e.getMessage() == null ? "internal error" : e.getMessage());
        }
    }

    static ResultSet queryId(PreparedStatement ps, long id) throws java.sql.SQLException {
        ps.setLong(1, id);
        return ps.executeQuery();
    }

    static void handleStatic(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.equals("/")) path = STATIC_DIR + "/index.html";
        else if (path.equals("/vue.global.prod.js")) path = VUE_JS;
        else path = STATIC_DIR + path;

        Path file = Path.of(path);
        if (!Files.isRegularFile(file)) {
            sendError(ex, 404, "not found");
            return;
        }
        byte[] bytes = Files.readAllBytes(file);
        String type = path.endsWith(".js") ? "application/javascript; charset=utf-8"
                  : path.endsWith(".css") ? "text/css; charset=utf-8"
                  : "text/html; charset=utf-8";
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
