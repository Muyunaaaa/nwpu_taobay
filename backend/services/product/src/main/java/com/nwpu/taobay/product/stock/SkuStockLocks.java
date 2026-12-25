package com.nwpu.taobay.product.stock;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductActor;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.TreeMap;

/** One order owns an immutable set of SKU quantities. Only LOCKED can change state. */
@Service
@Profile("product-db")
public class SkuStockLocks {
    public enum Status { LOCKED, CONFIRMED, RELEASED, EXPIRED }

    public record Item(String spuId, String skuId, int quantity) {}

    public record Reservation(
            String orderNo, String memberId, List<Item> items, Status status,
            Instant createdAt, Instant expiresAt, Instant updatedAt) {}

    // JDBC may interpret the server's wall clock in the JVM time zone. Read absolute instants.
    private static final String SELECT = """
            SELECT order_no, member_id, items, status,
                   UNIX_TIMESTAMP(created_at) * 1000000 AS created_us,
                   UNIX_TIMESTAMP(expires_at) * 1000000 AS expires_us,
                   UNIX_TIMESTAMP(updated_at) * 1000000 AS updated_us
            FROM product_sku_stock_lock
            """;
    private final JdbcTemplate db;
    private final CatalogLock catalog;
    private final ObjectMapper json;

    public SkuStockLocks(JdbcTemplate db, CatalogLock catalog, ObjectMapper json) {
        this.db = db;
        this.catalog = catalog;
        this.json = json;
    }

    public List<Reservation> list(String memberId, int page, int size) {
        id(memberId);
        if (page < 1 || size < 1 || size > 100) throw bad("Invalid pagination");
        return db.query(
                SELECT + " WHERE member_id=? ORDER BY created_at DESC,order_no DESC LIMIT ? OFFSET ?",
                this::read, Long.valueOf(memberId), size, (page - 1L) * size);
    }

    public Reservation get(String memberId, String orderNo) {
        id(memberId);
        validateOrder(orderNo);
        return db.query(SELECT + " WHERE member_id=? AND order_no=?", this::read, Long.valueOf(memberId), orderNo)
                .stream().findFirst().orElseThrow(SkuStockLocks::missing);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation reserve(String orderNo, String memberId, List<Item> input) {
        validateOrder(orderNo);
        id(memberId);
        var items = canonical(input);
        // Serialize with edits, deletion, publication changes and other reservations.
        catalog.acquire("0");
        var previous = find(orderNo);
        if (previous != null) {
            if (!previous.memberId().equals(memberId) || !previous.items().equals(items))
                throw conflict("Order number already has a different reservation");
            // Never resurrect a terminal order or extend its payment deadline on a retry.
            return previous;
        }

        // Shop category changes can unpublish a product while holding only its shop lock.
        // Acquire all affected shops in numeric order before checking saleability.
        JdbcClient.create(db)
                .sql("SELECT DISTINCT shop_id FROM product_spu WHERE spu_id IN (:ids)"
                        + " AND shop_id IS NOT NULL ORDER BY shop_id")
                .param("ids", items.stream().map(i -> Long.valueOf(i.spuId())).toList())
                .query(String.class)
                .list()
                .forEach(catalog::acquire);
        for (var item : items) {
            int changed = db.update("""
                    UPDATE product_sku s JOIN product_spu p ON p.spu_id=s.spu_id
                    SET s.available_stock=s.available_stock-?, s.locked_stock=s.locked_stock+?
                    WHERE s.sku_id=? AND s.spu_id=? AND p.published=TRUE AND s.available_stock>=?
                    """, item.quantity(), item.quantity(), item.skuId(), item.spuId(), item.quantity());
            if (changed != 1) throw conflict("SKU unavailable or insufficient stock");
        }
        db.update("""
                INSERT INTO product_sku_stock_lock(order_no,member_id,items,status,expires_at)
                VALUES(?,?,?,'LOCKED',CURRENT_TIMESTAMP(6) + INTERVAL 30 MINUTE)
                """, orderNo, memberId, encode(items));
        return get(memberId, orderNo);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void confirm(String orderNo) {
        finish(orderNo, Status.CONFIRMED);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void release(String orderNo) {
        finish(orderNo, Status.RELEASED);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void expire(String orderNo) {
        finish(orderNo, Status.EXPIRED);
    }

    private void finish(String orderNo, Status target) {
        validateOrder(orderNo);
        catalog.acquire("0");
        var order = find(orderNo);
        if (order == null) throw missing();
        if (order.status() == target
                || (target == Status.RELEASED && order.status() == Status.EXPIRED)) return;
        if (order.status() != Status.LOCKED) {
            if (target == Status.EXPIRED) return; // A payment or cancellation won the race.
            throw conflict("Reservation already finalized");
        }
        // Recheck the deadline in the database after waiting for the lock.
        String deadline = switch (target) {
            case CONFIRMED -> " AND expires_at>CURRENT_TIMESTAMP(6)";
            case EXPIRED -> " AND expires_at<=CURRENT_TIMESTAMP(6)";
            case RELEASED -> "";
            default -> throw new IllegalArgumentException("Invalid target status");
        };
        int changed = db.update(
                "UPDATE product_sku_stock_lock SET status=? WHERE order_no=? AND status='LOCKED'"
                        + deadline, target.name(), orderNo);
        if (changed != 1) {
            if (target == Status.EXPIRED) return;
            throw conflict("Reservation expired");
        }

        for (var item : order.items()) {
            int quantity = item.quantity();
            // Sellable stock fell at reservation time. Only release adds it back.
            int restored = target == Status.CONFIRMED ? 0 : quantity;
            if (db.update("""
                    UPDATE product_sku SET locked_stock=locked_stock-?, available_stock=available_stock+?
                    WHERE sku_id=? AND spu_id=? AND locked_stock>=?
                    """, quantity, restored, item.skuId(), item.spuId(), quantity) != 1)
                throw conflict("Reserved stock is unavailable");
            if (target == Status.CONFIRMED) {
                // Legacy SPUs have no aggregate. Preserve NULL rather than guessing a total.
                db.update("UPDATE product_spu SET total_stock=total_stock-? WHERE spu_id=?",
                        quantity, item.spuId());
            }
        }
    }

    private Reservation find(String orderNo) {
        return db.query(SELECT + " WHERE order_no=?", this::read, orderNo)
                .stream().findFirst().orElse(null);
    }

    private Reservation read(ResultSet rs, int row) throws SQLException {
        try {
            List<Item> items = json.readValue(rs.getString("items"), new TypeReference<>() {});
            return new Reservation(
                    rs.getString("order_no"), rs.getString("member_id"), List.copyOf(items),
                    Status.valueOf(rs.getString("status")),
                    Instant.EPOCH.plus(rs.getLong("created_us"), ChronoUnit.MICROS),
                    Instant.EPOCH.plus(rs.getLong("expires_us"), ChronoUnit.MICROS),
                    Instant.EPOCH.plus(rs.getLong("updated_us"), ChronoUnit.MICROS));
        } catch (JsonProcessingException e) {
            throw new DataRetrievalFailureException("Invalid reservation items", e);
        }
    }

    private String encode(List<Item> items) {
        try {
            return json.writeValueAsString(items);
        } catch (JsonProcessingException e) {
            throw new DataRetrievalFailureException("Cannot encode reservation items", e);
        }
    }

    private static List<Item> canonical(List<Item> input) {
        if (input == null || input.isEmpty() || input.size() > 100)
            throw bad("Expected 1 to 100 items");
        var sorted = new TreeMap<Long, Item>();
        for (var item : input) {
            if (item == null || item.quantity() <= 0) throw bad("Positive quantity required");
            id(item.spuId());
            id(item.skuId());
            if (sorted.put(Long.valueOf(item.skuId()), item) != null) throw bad("Duplicate SKU");
        }
        return List.copyOf(sorted.values());
    }

    private static void id(String value) {
        try {
            ProductActor.id(value);
        } catch (IllegalArgumentException e) {
            throw bad("Positive ID string required");
        }
    }

    private static void validateOrder(String value) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}"))
            throw bad("Invalid order number");
    }

    static ResponseStatusException bad(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Reservation not found");
    }
}
