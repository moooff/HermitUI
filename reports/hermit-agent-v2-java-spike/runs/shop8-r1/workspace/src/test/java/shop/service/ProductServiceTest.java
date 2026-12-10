package shop.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shop.model.Order;
import shop.model.Product;
import shop.repository.Db;
import shop.repository.ProductRepository;

import java.io.File;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for product rules and CSV import. */
class ProductServiceTest {
    private Db db;
    private ProductService products;

    @BeforeEach
    void setUp() throws Exception {
        File f = File.createTempFile("shop-test", ".db");
        f.delete();
        db = new Db(f.getAbsolutePath());
        products = new ProductService(new ProductRepository(db));
    }

    @AfterEach
    void tearDown() { db.close(); }

    @Test
    void createValidatesFields() {
        assertThrows(ServiceException.class, () -> products.create("", "X", 1, 0, 0));
        assertThrows(ServiceException.class, () -> products.create("S", "X", 0, 0, 0));
        assertThrows(ServiceException.class, () -> products.create("S", "X", 1, -1, 0));
    }

    @Test
    void duplicateSkuFails() {
        products.create("A", "Apple", 100, 5, 0);
        assertThrows(ServiceException.class, () -> products.create("A", "Apple 2", 100, 5, 0));
    }

    @Test
    void adjustNeverBelowZero() {
        Product p = products.create("A", "Apple", 100, 5, 0);
        assertThrows(ServiceException.class, () -> products.adjust(p.id, -6, "test"));
        Product after = products.adjust(p.id, -5, "test");
        assertEquals(0, after.stock);
    }

    @Test
    void productUsedInOrderCannotBeDeleted() throws Exception {
        Product p = products.create("A", "Apple", 100, 5, 0);
        OrderService orders = new OrderService(new shop.repository.OrderRepository(db), new ProductRepository(db));
        Order o = orders.create("Alice");
        orders.addLine(o.id, p.id, 1, null);
        assertThrows(ServiceException.class, () -> products.delete(p.id));
        // unused product can be deleted
        Product q = products.create("B", "Banana", 100, 5, 0);
        products.delete(q.id);
        assertThrows(ServiceException.class, () -> products.get(q.id));
    }

    @Test
    void importCreatesAndUpdates() {
        String csv = "sku,name,price,stock,reorder\nA,Apple,100,5,1\nB,Banana,50,10,0\n";
        assertEquals(2, products.importCsv(csv));
        // update the known sku
        String csv2 = "sku,name,price,stock,reorder\nA,Apple,120,7,1\n";
        assertEquals(1, products.importCsv(csv2));
        assertEquals(120, products.get(products.findBySku("A").get().id).priceCents);
    }

    @Test
    void importFailsAtomicallyOnBadRow() {
        String csv = "sku,name,price,stock,reorder\nA,Apple,100,5,1\nBAD,,0,-1,0\n";
        assertThrows(ServiceException.class, () -> products.importCsv(csv));
        // nothing imported
        assertTrue(products.findBySku("A").isEmpty());
    }
}
