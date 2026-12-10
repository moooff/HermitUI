package shop.http;

import com.sun.net.httpserver.HttpExchange;
import shop.model.User;

import java.io.IOException;

public class ReportHandler {
    private final App app;

    public ReportHandler(App app) { this.app = app; }

    public void summary(HttpExchange ex) throws IOException {
        User u = app.bearerUser(ex);
        if (u == null) { app.sendError(ex, 401, "authentication required"); return; }
        app.sendJson(ex, 200, app.orders.summary());
    }
}
