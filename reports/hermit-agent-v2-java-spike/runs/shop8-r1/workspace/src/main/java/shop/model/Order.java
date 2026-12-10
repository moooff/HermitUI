package shop.model;

import java.util.List;

public class Order {
    public long id;
    public String customerName;
    public String status; // draft, placed, shipped, cancelled
    public long createdAt; // epoch millis
    public List<OrderLine> lines;

    public Order() {}
    public Order(long id, String customerName, String status, long createdAt, List<OrderLine> lines) {
        this.id = id;
        this.customerName = customerName;
        this.status = status;
        this.createdAt = createdAt;
        this.lines = lines;
    }

    public long totalCents() {
        long t = 0;
        if (lines != null) for (OrderLine l : lines) t += l.quantity * l.unitPriceCents;
        return t;
    }
}
