package shop.service;

import shop.model.Product;
import shop.model.StockMovement;
import shop.repository.ProductRepository;

import java.util.List;
import java.util.Optional;

public class ProductService {
    private final ProductRepository products;

    public ProductService(ProductRepository products) {
        this.products = products;
    }

    public ProductRepository repo() { return products; }

    public java.util.Optional<Product> findBySku(String sku) {
        return products.findBySku(sku);
    }

    public List<Product> search(String q, boolean lowStock, String sort, int limit, int offset) {
        if (limit < 1 || limit > 1000) throw ServiceException.badRequest("limit must be 1..1000");
        if (offset < 0) throw ServiceException.badRequest("offset must be >= 0");
        if (sort != null && !List.of("name", "sku", "stock").contains(sort))
            throw ServiceException.badRequest("sort must be one of name, sku, stock");
        return products.search(q, lowStock, sort, limit, offset);
    }

    public Product get(long id) {
        return products.findById(id).orElseThrow(() -> ServiceException.notFound("product " + id + " not found"));
    }

    public Product create(String sku, String name, long priceCents, long stock, long reorderLevel) {
        validate(sku, name, priceCents, stock, reorderLevel);
        if (products.findBySku(sku).isPresent())
            throw ServiceException.conflict("sku " + sku + " already exists");
        long id = products.insert(sku, name, priceCents, stock, reorderLevel);
        if (stock != 0) products.insertMovement(id, stock, "initial stock", null, System.currentTimeMillis());
        return get(id);
    }

    public Product update(long id, String sku, String name, long priceCents, long reorderLevel) {
        Product p = get(id);
        validate(sku, name, priceCents, p.stock, reorderLevel);
        if (!sku.equals(p.sku) && products.findBySku(sku).isPresent())
            throw ServiceException.conflict("sku " + sku + " already exists");
        products.update(id, sku, name, priceCents, reorderLevel);
        return get(id);
    }

    public void delete(long id) {
        get(id);
        if (products.usedInOrders(id))
            throw ServiceException.conflict("product " + id + " is used in an order and can't be deleted");
        products.delete(id);
    }

    public Product adjust(long id, long change, String reason) {
        Product p = get(id);
        if (reason == null || reason.isBlank())
            throw ServiceException.badRequest("reason is required");
        long newStock = p.stock + change;
        if (newStock < 0)
            throw ServiceException.conflict("adjustment would take stock of " + p.sku + " below 0");
        products.setStock(id, newStock);
        products.insertMovement(id, change, reason, null, System.currentTimeMillis());
        return get(id);
    }

    public List<StockMovement> movements(long id) {
        get(id);
        return products.movements(id);
    }

    /**
     * CSV import: header row required, columns sku,name,price,stock[,reorder_level].
     * A new sku is created, a known one updated. If any row is invalid nothing is
     * imported and the error names the row.
     */
    public int importCsv(String csv) {
        String[] lines = csv.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        List<String> rows = new java.util.ArrayList<>();
        for (String l : lines) if (!l.isBlank()) rows.add(l);
        if (rows.size() < 2) throw ServiceException.badRequest("CSV needs a header row and at least one data row");
        String[] header = splitCsv(rows.get(0));
        if (header.length < 3 || !header[0].trim().equalsIgnoreCase("sku")
                || !header[1].trim().equalsIgnoreCase("name")
                || !header[2].trim().equalsIgnoreCase("price")) {
            throw ServiceException.badRequest("CSV header must be sku,name,price[,reorder_level]");
        }
        // Apply in one transaction: if any row is invalid nothing is imported.
        java.sql.Connection c = products.dbConnection();
        boolean wasAuto = true;
        try { wasAuto = c.getAutoCommit(); } catch (java.sql.SQLException ignored) {}
        boolean ok = false;
        try {
            c.setAutoCommit(false);
            int imported = 0;
            for (int i = 1; i < rows.size(); i++) {
                String[] f = splitCsv(rows.get(i));
                String where = "row " + (i + 1);
                if (f.length < 3) throw ServiceException.badRequest(where + ": needs sku,name,price columns");
                String sku = f[0].trim();
                String name = f[1].trim();
                if (sku.isEmpty() || name.isEmpty())
                    throw ServiceException.badRequest(where + ": sku and name must not be empty");
                long price;
                try { price = Long.parseLong(f[2].trim()); }
                catch (NumberFormatException e) { throw ServiceException.badRequest(where + ": price is not a number"); }
                if (price <= 0) throw ServiceException.badRequest(where + ": price must be above 0");
                long stock = 0, reorder = 0;
                if (f.length > 3 && !f[3].trim().isEmpty()) {
                    try { stock = Long.parseLong(f[3].trim()); }
                    catch (NumberFormatException e) { throw ServiceException.badRequest(where + ": stock is not a number"); }
                    if (stock < 0) throw ServiceException.badRequest(where + ": stock must be >= 0");
                }
                if (f.length > 4 && !f[4].trim().isEmpty()) {
                    try { reorder = Long.parseLong(f[4].trim()); }
                    catch (NumberFormatException e) { throw ServiceException.badRequest(where + ": reorder_level is not a number"); }
                    if (reorder < 0) throw ServiceException.badRequest(where + ": reorder_level must be >= 0");
                }
                Optional<Product> existing = products.findBySku(sku);
                if (existing.isPresent()) {
                    products.update(existing.get().id, sku, name, price, reorder);
                    long newStock = existing.get().stock;
                    if (f.length > 3 && !f[3].trim().isEmpty() && newStock != stock) {
                        products.setStock(existing.get().id, stock);
                        products.insertMovement(existing.get().id, stock - newStock, "CSV import", null, System.currentTimeMillis());
                    }
                } else {
                    long id = products.insert(sku, name, price, stock, reorder);
                    if (stock != 0) products.insertMovement(id, stock, "CSV import", null, System.currentTimeMillis());
                }
                imported++;
            }
            c.commit();
            ok = true;
            return imported;
        } catch (java.sql.SQLException e) {
            throw new RuntimeException(e);
        } finally {
            if (!ok) {
                try { c.rollback(); } catch (java.sql.SQLException ignored) {}
            }
            try { c.setAutoCommit(wasAuto); } catch (java.sql.SQLException ignored) {}
        }
    }

    public String exportCsv() {
        StringBuilder sb = new StringBuilder("sku,name,price,stock,reorder_level\n");
        for (Product p : products.search(null, false, "sku", 100000, 0)) {
            sb.append(csv(p.sku)).append(',')
              .append(csv(p.name)).append(',')
              .append(p.priceCents).append(',')
              .append(p.stock).append(',')
              .append(p.reorderLevel).append('\n');
        }
        return sb.toString();
    }

    private static String csv(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n"))
            return '"' + s.replace("\"", "\"\"") + '"';
        return s;
    }

    private static String[] splitCsv(String line) {
        java.util.List<String> out = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
                    else inQuotes = false;
                } else cur.append(c);
            } else if (c == '"') inQuotes = true;
            else if (c == ',') { out.add(cur.toString()); cur.setLength(0); }
            else cur.append(c);
        }
        out.add(cur.toString());
        return out.toArray(new String[0]);
    }

    private void validate(String sku, String name, long priceCents, long stock, long reorderLevel) {
        if (sku == null || sku.isBlank()) throw ServiceException.badRequest("sku must not be empty");
        if (name == null || name.isBlank()) throw ServiceException.badRequest("name must not be empty");
        if (priceCents <= 0) throw ServiceException.badRequest("price must be above 0");
        if (stock < 0) throw ServiceException.badRequest("stock must be >= 0");
        if (reorderLevel < 0) throw ServiceException.badRequest("reorder_level must be >= 0");
    }
}
