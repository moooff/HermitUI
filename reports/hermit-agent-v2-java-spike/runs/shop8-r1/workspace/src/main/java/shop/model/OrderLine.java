package shop.model;

public class OrderLine {
    public long id;
    public long productId;
    public String productSku;
    public String productName;
    public long quantity;
    public long unitPriceCents; // price at the time the line was added

    public OrderLine() {}
    public OrderLine(long id, long productId, String productSku, String productName, long quantity, long unitPriceCents) {
        this.id = id;
        this.productId = productId;
        this.productSku = productSku;
        this.productName = productName;
        this.quantity = quantity;
        this.unitPriceCents = unitPriceCents;
    }
}
