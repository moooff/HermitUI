package shop.model;

public class Product {
    public long id;
    public String sku;
    public String name;
    public long priceCents;
    public long stock;
    public long reorderLevel;

    public Product() {}
    public Product(long id, String sku, String name, long priceCents, long stock, long reorderLevel) {
        this.id = id;
        this.sku = sku;
        this.name = name;
        this.priceCents = priceCents;
        this.stock = stock;
        this.reorderLevel = reorderLevel;
    }
}
