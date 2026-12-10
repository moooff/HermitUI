package issuetracker.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import issuetracker.service.ServiceException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Function;

/** Base handler: reads the JSON body and answers JSON; maps ServiceException to status. */
public class ApiHandler implements HttpHandler {

    protected final Function<Request, Response> dispatch;

    protected ApiHandler(Function<Request, Response> dispatch) {
        this.dispatch = dispatch;
    }

    public record Request(HttpExchange exchange, Map<String, Object> body) {}

    public record Response(int status, Object payload) {}

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            String raw = readBody(exchange);
            Map<String, Object> body = raw.isEmpty() ? Map.of() : Json.parseObject(raw);
            Response r = dispatch.apply(new Request(exchange, body));
            send(exchange, r.status(), r.payload());
        } catch (ServiceException e) {
            send(exchange, e.status, Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            send(exchange, 400, Map.of("error", "invalid JSON: " + e.getMessage()));
        } catch (Exception e) {
            send(exchange, 500, Map.of("error", "internal error: " + e));
        } finally {
            exchange.close();
        }
    }

    protected static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    protected static void send(HttpExchange exchange, int status, Object payload) throws IOException {
        byte[] bytes = Json.write(payload).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
