package shop.model;

public class StockMovement {
    public long id;
    public long productId;
    public long change;
    public String reason;
    public String username;
    public long time; // epoch millis

    public StockMovement() {}
    public StockMovement(long id, long productId, long change, String reason, String username, long time) {
        this.id = id;
        this.productId = productId;
        this.change = change;
        this.reason = reason;
        this.username = username;
        this.time = time;
    }
}
