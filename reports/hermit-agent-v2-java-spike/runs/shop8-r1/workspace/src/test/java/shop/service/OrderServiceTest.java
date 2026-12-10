package shop.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shop.model.Order;
import shop.model.OrderLine;
import shop.model.Product;
import shop.repository.Db;
import shop.repository.OrderRepository;
import shop.repository.ProductRepository;

import java.io.File;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for the order business rules. */
class OrderServiceTest {
    private Db db;
    private ProductService products;
    private OrderService orders;
    private long appleId, pearId;

    @BeforeEach
    void setUp() throws Exception {
        File f = File.createTempFile("shop-test", ".db");
        f.delete();
        db = new Db(f.getAbsolutePath());
        ProductRepository pr = new ProductRepository(db);
        OrderRepository or = new OrderRepository(db);
        products = new ProductService(pr);
        orders = new OrderService(or, pr);

        appleId = products.create("A1", "Apple", 100, 10, 0).id;
        pearId = products.create("P1", "Pear", 200, 5, 0).id;
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    private Order draft(String customer) {
        return orders.create(customer);
    }

    @Test
    void draftCanAddLines() {
        Order o = draft("Alice");
        OrderLine l = orders.addLine(o.id, appleId, 2, null);
        assertEquals(2, l.quantity);
        assertEquals(100, l.unitPriceCents); // price captured from product
    }

    @Test
    void placeConsumesStock() {
        Order o = draft("Alice");
        orders.addLine(o.id, appleId, 3, null);
        Order placed = orders.place(o.id);
        assertEquals("placed", placed.status);
        assertEquals(7, products.get(appleId).stock);
    }

    @Test
    void placeWithInsufficientStockFailsAndChangesNothing() {
        Order o = draft("Alice");
        orders.addLine(o.id, appleId, 100, null); // only 10 in stock
        assertThrows(ServiceException.class, () -> orders.place(o.id));
        assertEquals("draft", orders.get(o.id).status);
        assertEquals(10, products.get(appleId).stock);
    }

    @Test
    void placeEmptyOrderFails() {
        Order o = draft("Alice");
        assertThrows(ServiceException.class, () -> orders.place(o.id));
    }

    @Test
    void cancelPlacedRestoresStock() {
        Order o = draft("Alice");
        orders.addLine(o.id, appleId, 3, null);
        orders.place(o.id);
        assertEquals(7, products.get(appleId).stock);
        Order cancelled = orders.cancel(o.id);
        assertEquals("cancelled", cancelled.status);
        assertEquals(10, products.get(appleId).stock);
    }

    @Test
    void transitionsEnforced() {
        Order o = draft("Alice");
        orders.addLine(o.id, appleId, 1, null);
        orders.place(o.id);
        orders.ship(o.id);
        // shipped -> anything is 409
        assertThrows(ServiceException.class, () -> orders.ship(o.id));
        assertThrows(ServiceException.class, () -> orders.place(o.id));
        assertThrows(ServiceException.class, () -> orders.cancel(o.id));
    }

    @Test
    void draftOrPlacedCanBeCancelled() {
        Order d = draft("Alice");
        assertEquals("cancelled", orders.cancel(d.id).status);

        Order p = draft("Bob");
        p = orders.addLine(p.id, pearId, 1, null) == null ? p : p;
        orders.place(p.id);
        assertEquals("cancelled", orders.cancel(p.id).status);
    }

    @Test
    void lineQtyAndPriceValidation() {
        Order o = draft("Alice");
        assertThrows(ServiceException.class, () -> orders.addLine(o.id, appleId, 0, null));
        assertThrows(ServiceException.class, () -> orders.addLine(o.id, appleId, 1, 0L));
        assertThrows(ServiceException.class, () -> orders.addLine(o.id, 99999, 1, null));
    }

    @Test
    void linesOnlyInDraft() {
        Order o = draft("Alice");
        orders.addLine(o.id, appleId, 1, null);
        orders.place(o.id);
        Order placed = orders.get(o.id);
        assertEquals(1, placed.lines.size());
        assertThrows(ServiceException.class, () -> orders.addLine(o.id, pearId, 1, null));
        assertThrows(ServiceException.class, () -> orders.removeLine(o.id, placed.lines.get(0).id));
    }

    @Test
    void deleteOnlyDrafts() {
        Order o = draft("Alice");
        orders.delete(o.id);
        assertThrows(ServiceException.class, () -> orders.get(o.id));

        Order p = draft("Bob");
        orders.addLine(p.id, appleId, 1, null);
        orders.place(p.id);
        assertThrows(ServiceException.class, () -> orders.delete(p.id));
    }
}
