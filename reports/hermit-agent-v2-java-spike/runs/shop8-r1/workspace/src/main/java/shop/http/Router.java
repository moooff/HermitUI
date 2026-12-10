package shop.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;

/** Routes /api/... to the handlers; everything else falls back to static files. */
public class Router implements HttpHandler {
    private final App app;
    private final AuthHandler authHandler;
    private final ProductHandler productHandler;
    private final OrderHandler orderHandler;
    private final UserHandler userHandler;
    private final ReportHandler reportHandler;
    private final StaticHandler staticHandler;

    public Router(App app) {
        this.app = app;
        this.authHandler = new AuthHandler(app);
        this.productHandler = new ProductHandler(app);
        this.orderHandler = new OrderHandler(app);
        this.userHandler = new UserHandler(app);
        this.reportHandler = new ReportHandler(app);
        this.staticHandler = new StaticHandler(app);
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            route(ex);
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        } catch (RuntimeException e) {
            e.printStackTrace();
            app.sendError(ex, 500, "internal error: " + e.getMessage());
        } finally {
            ex.close();
        }
    }

    private void route(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();

        if (path.startsWith("/api/")) {
            api(ex, path, method);
        } else {
            staticHandler.serve(ex, path);
        }
    }

    private void api(HttpExchange ex, String path, String method) throws IOException {
        String[] parts = path.substring("/api".length()).split("/");
        // parts[0] is "" for /api/..., so segments start at 1
        if (parts.length < 2) { app.sendError(ex, 404, "not found"); return; }
        String seg1 = parts[1];
        String seg2 = parts.length > 2 ? parts[2] : null;
        String seg3 = parts.length > 3 ? parts[3] : null;

        switch (seg1) {
            case "login" -> { if ("POST".equals(method)) authHandler.login(ex); else methodNotAllowed(ex); }
            case "logout" -> { if ("POST".equals(method)) authHandler.logout(ex); else methodNotAllowed(ex); }

            case "products" -> {
                if (seg2 == null) {
                    switch (method) {
                        case "GET" -> productHandler.list(ex);
                        case "POST" -> productHandler.create(ex);
                        default -> methodNotAllowed(ex);
                    }
                } else if ("export.csv".equals(seg2) && "GET".equals(method)) {
                    productHandler.exportCsv(ex);
                } else if ("import".equals(seg2) && "POST".equals(method)) {
                    productHandler.importCsv(ex);
                } else if (seg3 == null) {
                    long id = idOr400(ex, seg2);
                    if (id < 0) return;
                    switch (method) {
                        case "GET" -> productHandler.get(ex, id);
                        case "PUT" -> productHandler.update(ex, id);
                        case "DELETE" -> productHandler.delete(ex, id);
                        default -> methodNotAllowed(ex);
                    }
                } else if (seg3 == null) {
                    methodNotAllowed(ex);
                } else {
                    long id = idOr400(ex, seg2);
                    if (id < 0) return;
                    switch (seg3) {
                        case "adjust" -> { if ("POST".equals(method)) productHandler.adjust(ex, id); else methodNotAllowed(ex); }
                        case "movements" -> { if ("GET".equals(method)) productHandler.movements(ex, id); else methodNotAllowed(ex); }
                        default -> app.sendError(ex, 404, "not found");
                    }
                }
            }

            case "orders" -> {
                if (seg2 == null) {
                    switch (method) {
                        case "GET" -> orderHandler.list(ex);
                        case "POST" -> orderHandler.create(ex);
                        default -> methodNotAllowed(ex);
                    }
                } else if (seg3 == null) {
                    long id = idOr400(ex, seg2);
                    if (id < 0) return;
                    switch (method) {
                        case "GET" -> orderHandler.get(ex, id);
                        case "DELETE" -> orderHandler.delete(ex, id);
                        default -> methodNotAllowed(ex);
                    }
                } else if ("lines".equals(seg3)) {
                    long id = idOr400(ex, seg2);
                    if (id < 0) return;
                    String seg4 = parts.length > 4 ? parts[4] : null;
                    if (seg4 == null) {
                        if ("POST".equals(method)) orderHandler.addLine(ex, id);
                        else methodNotAllowed(ex);
                    } else {
                        long lineId = idOr400(ex, seg4);
                        if (lineId < 0) return;
                        switch (method) {
                            case "PUT" -> orderHandler.changeLine(ex, id, lineId);
                            case "DELETE" -> orderHandler.removeLine(ex, id, lineId);
                            default -> methodNotAllowed(ex);
                        }
                    }
                } else {
                    long id = idOr400(ex, seg2);
                    if (id < 0) return;
                    switch (seg3) {
                        case "place", "ship", "cancel" -> {
                            if ("POST".equals(method)) orderHandler.transition(ex, id, seg3);
                            else methodNotAllowed(ex);
                        }
                        default -> app.sendError(ex, 404, "not found");
                    }
                }
            }

            case "users" -> {
                if (seg2 == null) {
                    if ("GET".equals(method)) userHandler.list(ex);
                    else if ("POST".equals(method)) userHandler.create(ex);
                    else methodNotAllowed(ex);
                } else if (seg3 == null) {
                    long id = idOr400(ex, seg2);
                    if (id < 0) return;
                    if ("PUT".equals(method)) userHandler.changeRole(ex, id);
                    else if ("DELETE".equals(method)) userHandler.delete(ex, id);
                    else methodNotAllowed(ex);
                } else {
                    app.sendError(ex, 404, "not found");
                }
            }

            case "reports" -> {
                if ("summary".equals(seg2) && "GET".equals(method)) reportHandler.summary(ex);
                else app.sendError(ex, 404, "not found");
            }

            default -> app.sendError(ex, 404, "not found");
        }
    }

    private String seg4(HttpExchange ex, String[] parts) {
        return parts.length > 4 ? parts[3] : null;
    }

    private long idOr400(HttpExchange ex, String s) throws IOException {
        try {
            long id = Long.parseLong(s);
            if (id < 1) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException e) {
            app.sendError(ex, 400, "id must be a positive integer");
            return -1;
        }
    }

    private void methodNotAllowed(HttpExchange ex) throws IOException {
        app.sendError(ex, 405, "method not allowed");
    }
}
