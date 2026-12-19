package com.nwpu.taobay.product.cart;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductActor;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

@Service
@Profile("product-db")
public class MemberShoppingCart {
    public enum Action {
        ADD,
        SET
    }

    public enum Delivery {
        EXPRESS,
        LOCAL,
        PICKUP
    }

    public record Change(
            Action action,
            String spuId,
            String skuId,
            String cartItemId,
            int quantity,
            Delivery deliveryMethod) {}

    public record Changed(String cartItemId, int quantity) {}

    public record Item(
            String cartItemId,
            String spuId,
            String skuId,
            String shopId,
            String name,
            String mainImage,
            Map<String, String> specs,
            int quantity,
            Delivery deliveryMethod,
            boolean selected,
            boolean valid,
            String invalidReason,
            String unitPriceFen,
            String subtotalFen,
            Integer availableStock) {}

    public record Shop(String shopId, List<Item> items) {}

    public record Info(List<Shop> shops, String count, String validCount, String selectedCount) {}

    public record Count(String count, String validCount) {}

    public record Quote(
            String pricingBasis,
            String originalAmountFen,
            String selectedCount,
            List<Item> items) {}

    public record Expired(List<Item> items) {}

    private static final int BATCH_SIZE = 500;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final CatalogLock catalogs;

    public MemberShoppingCart(JdbcTemplate db, ObjectMapper json, CatalogLock catalogs) {
        this.db = db;
        this.json = json;
        this.catalogs = catalogs;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Changed change(String member, String key, Change input) {
        id(member);
        validate(input);
        if (input.action() == Action.ADD && (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")))
            throw bad("ADD requires a valid Idempotency-Key");
        memberLock(member);
        if (input.action() == Action.ADD) {
            var old =
                    db.queryForList(
                            "SELECT request_payload,response_json FROM product_member_cart_request"
                                    + " WHERE member_id=? AND request_key=?",
                            member,
                            key);
            if (!old.isEmpty()) {
                if (!tree(old.get(0).get("request_payload")).equals(json.valueToTree(input)))
                    throw conflict("Idempotency-Key payload differs");
                return decode(old.get(0).get("response_json"), new TypeReference<Changed>() {});
            }
        }
        catalogs.acquire("0");
        Map<String, Object> old = null;
        if (input.action() == Action.SET) old = owned(member, input.cartItemId());
        String spu = input.action() == Action.ADD ? input.spuId() : old.get("spu_id").toString();
        String sku = input.action() == Action.ADD ? input.skuId() : old.get("sku_id").toString();
        var product = product(spu, sku);
        String shop = string(product.get("shop_id"));
        if (shop != null) catalogs.acquire(shop);
        // Merchant category invalidation holds only the shop lock; refresh after waiting for it.
        product = product(spu, sku);
        if (input.action() == Action.ADD) {
            var existing =
                    db.queryForList(
                            "SELECT * FROM product_member_cart_item WHERE member_id=? AND sku_id=?",
                            member,
                            sku);
            if (!existing.isEmpty()) {
                old = existing.get(0);
                if (!old.get("spu_id").toString().equals(spu))
                    throw conflict("SKU product changed");
            }
        }
        long quantity = input.quantity();
        if (input.action() == Action.ADD && old != null)
            quantity += ((Number) old.get("quantity")).intValue();
        if (quantity > Integer.MAX_VALUE) throw conflict("Quantity overflow");
        String reason = invalid(product, (int) quantity);
        if (reason != null) throw conflict(reason);
        String specs =
                encode(decode(product.get("specs"), new TypeReference<Map<String, String>>() {}));
        String itemId;
        if (old == null) {
            db.update(
                    "INSERT INTO"
                        + " product_member_cart_item(member_id,spu_id,sku_id,shop_id,name_snapshot,main_image_snapshot,specs_snapshot,quantity,delivery_method,selected,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,TRUE,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))",
                    member,
                    spu,
                    sku,
                    shop,
                    product.get("name"),
                    product.get("main_image"),
                    specs,
                    (int) quantity,
                    input.deliveryMethod().name());
            itemId = db.queryForObject("SELECT LAST_INSERT_ID()", String.class);
        } else {
            itemId = old.get("cart_item_id").toString();
            db.update(
                    "UPDATE product_member_cart_item SET"
                        + " shop_id=?,name_snapshot=?,main_image_snapshot=?,specs_snapshot=?,quantity=?,delivery_method=?,updated_at=CURRENT_TIMESTAMP(6)"
                        + " WHERE member_id=? AND cart_item_id=?",
                    shop,
                    product.get("name"),
                    product.get("main_image"),
                    specs,
                    (int) quantity,
                    input.deliveryMethod().name(),
                    member,
                    itemId);
        }
        var result = new Changed(itemId, (int) quantity);
        if (input.action() == Action.ADD)
            db.update(
                    "INSERT INTO"
                        + " product_member_cart_request(member_id,request_key,request_payload,response_json)"
                        + " VALUES(?,?,?,?)",
                    member,
                    key,
                    encode(input),
                    encode(result));
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Info info(String member) {
        var items = items(member);
        var grouped = new LinkedHashMap<String, List<Item>>();
        for (var item : items)
            grouped.computeIfAbsent(item.shopId(), k -> new ArrayList<>()).add(item);
        var shops = new ArrayList<Shop>();
        grouped.forEach((shop, rows) -> shops.add(new Shop(shop, List.copyOf(rows))));
        return new Info(shops, sum(items, 0), sum(items, 1), sum(items, 2));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Count count(String member) {
        memberLock(member);
        catalogLocks(member);
        var rows =
                db.queryForList(
                        "SELECT c.quantity,p.spu_id,p.published,s.sku_id,s.spu_id AS"
                            + " sku_spu_id,s.price,s.price_fen,s.available_stock FROM"
                            + " product_member_cart_item c LEFT JOIN product_spu p ON"
                            + " p.spu_id=c.spu_id LEFT JOIN product_sku s ON s.sku_id=c.sku_id"
                            + " WHERE c.member_id=?",
                        member);
        BigInteger total = BigInteger.ZERO, valid = BigInteger.ZERO;
        for (var row : rows) {
            int quantity = ((Number) row.get("quantity")).intValue();
            total = total.add(BigInteger.valueOf(quantity));
            if (invalid(row.get("spu_id") == null ? null : row, quantity) == null)
                valid = valid.add(BigInteger.valueOf(quantity));
        }
        return new Count(total.toString(), valid.toString());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Expired expired(String member) {
        return new Expired(items(member).stream().filter(i -> !i.valid()).toList());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Quote quote(String member) {
        return quote(items(member));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Quote select(String member, List<String> ids, boolean all, boolean selected) {
        memberLock(member);
        if (all) {
            db.update(
                    "UPDATE product_member_cart_item SET selected=?,updated_at=CURRENT_TIMESTAMP(6)"
                        + " WHERE member_id=?",
                    selected,
                    member);
        } else {
            var targets = targets(member, ids);
            for (int offset = 0; offset < targets.size(); offset += BATCH_SIZE) {
                var batch = targets.subList(offset, Math.min(offset + BATCH_SIZE, targets.size()));
                var args = new ArrayList<Object>();
                args.add(selected);
                args.add(member);
                args.addAll(batch);
                db.update(
                        "UPDATE product_member_cart_item SET"
                            + " selected=?,updated_at=CURRENT_TIMESTAMP(6) WHERE member_id=? AND"
                            + " cart_item_id IN ("
                                + placeholders(batch.size())
                                + ")",
                        args.toArray());
            }
        }
        return quote(itemsLocked(member));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(String member, List<String> ids) {
        memberLock(member);
        var targets = targets(member, ids);
        for (int offset = 0; offset < targets.size(); offset += BATCH_SIZE) {
            var batch = targets.subList(offset, Math.min(offset + BATCH_SIZE, targets.size()));
            var args = new ArrayList<Object>();
            args.add(member);
            args.addAll(batch);
            db.update(
                    "DELETE FROM product_member_cart_item WHERE member_id=? AND cart_item_id IN ("
                            + placeholders(batch.size())
                            + ")",
                    args.toArray());
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void clear(String member) {
        memberLock(member);
        db.update("DELETE FROM product_member_cart_item WHERE member_id=?", member);
    }

    private List<String> targets(String member, List<String> ids) {
        if (ids == null || ids.isEmpty()) throw bad("Nonempty cart item IDs required");
        var targets = new ArrayList<String>(ids);
        var unique = new HashSet<String>();
        for (String value : targets) {
            id(value);
            if (!unique.add(value)) throw bad("Duplicate cart item ID");
        }
        // Validate every batch before mutating any row. The member lock keeps this set stable.
        for (int offset = 0; offset < targets.size(); offset += BATCH_SIZE) {
            var batch = targets.subList(offset, Math.min(offset + BATCH_SIZE, targets.size()));
            var args = new ArrayList<Object>();
            args.add(member);
            args.addAll(batch);
            var owned =
                    db.queryForList(
                            "SELECT cart_item_id FROM product_member_cart_item WHERE member_id=?"
                                + " AND cart_item_id IN ("
                                    + placeholders(batch.size())
                                    + ")",
                            args.toArray());
            if (owned.size() != batch.size())
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart item not found");
        }
        return targets;
    }

    private static String placeholders(int size) {
        return String.join(",", Collections.nCopies(size, "?"));
    }

    private List<Item> items(String member) {
        memberLock(member);
        return itemsLocked(member);
    }

    private void catalogLocks(String member) {
        catalogs.acquire("0");
        // One discovery query, then deterministic shop locks. Refresh live values after all locks.
        var shops =
                db.queryForList(
                        "SELECT DISTINCT p.shop_id FROM product_member_cart_item c JOIN product_spu"
                            + " p ON p.spu_id=c.spu_id WHERE c.member_id=? AND p.shop_id IS NOT"
                            + " NULL ORDER BY p.shop_id",
                        member);
        for (var shop : shops) catalogs.acquire(shop.get("shop_id").toString());
    }

    private List<Item> itemsLocked(String member) {
        catalogLocks(member);
        var rows =
                db.queryForList(
                        "SELECT c.*,p.spu_id AS current_spu_id,p.shop_id AS"
                            + " current_shop_id,p.name,p.main_image,p.published,s.sku_id AS"
                            + " current_sku_id,s.spu_id AS"
                            + " sku_spu_id,s.specs,s.price,s.price_fen,s.available_stock FROM"
                            + " product_member_cart_item c LEFT JOIN product_spu p ON"
                            + " p.spu_id=c.spu_id LEFT JOIN product_sku s ON s.sku_id=c.sku_id"
                            + " WHERE c.member_id=? ORDER BY c.cart_item_id",
                        member);
        var result = new ArrayList<Item>(rows.size());
        for (var row : rows) {
            Map<String, Object> current = null;
            if (row.get("current_spu_id") != null) {
                current = new HashMap<>(row);
                current.put("spu_id", row.get("current_spu_id"));
                current.put("shop_id", row.get("current_shop_id"));
                current.put("sku_id", row.get("current_sku_id"));
            }
            result.add(item(row, current));
        }
        return result;
    }

    private Item item(Map<String, Object> row, Map<String, Object> current) {
        String spu = row.get("spu_id").toString(), sku = row.get("sku_id").toString();
        int quantity = ((Number) row.get("quantity")).intValue();
        String reason = invalid(current, quantity);
        boolean valid = reason == null;
        boolean currentSku =
                current != null
                        && current.get("sku_id") != null
                        && current.get("spu_id")
                                .toString()
                                .equals(current.get("sku_spu_id").toString());
        BigInteger fen = currentSku ? fen(current) : null;
        return new Item(
                row.get("cart_item_id").toString(),
                spu,
                sku,
                !currentSku ? string(row.get("shop_id")) : string(current.get("shop_id")),
                !currentSku ? row.get("name_snapshot").toString() : current.get("name").toString(),
                !currentSku
                        ? string(row.get("main_image_snapshot"))
                        : string(current.get("main_image")),
                decode(
                        currentSku ? current.get("specs") : row.get("specs_snapshot"),
                        new TypeReference<Map<String, String>>() {}),
                quantity,
                Delivery.valueOf(row.get("delivery_method").toString()),
                flag(row.get("selected")),
                valid,
                reason,
                fen == null ? null : fen.toString(),
                valid ? fen.multiply(BigInteger.valueOf(quantity)).toString() : null,
                !currentSku || current.get("available_stock") == null
                        ? null
                        : ((Number) current.get("available_stock")).intValue());
    }

    private Map<String, Object> product(String spu, String sku) {
        var result = findProduct(spu, sku);
        String reason = invalid(result, 1);
        if (reason != null) throw conflict(reason);
        return result;
    }

    private Map<String, Object> findProduct(String spu, String sku) {
        var products =
                db.queryForList(
                        "SELECT p.*,s.sku_id,s.spu_id AS"
                                + " sku_spu_id,s.specs,s.price,s.price_fen,s.available_stock FROM"
                                + " product_spu p LEFT JOIN product_sku s ON s.sku_id=? WHERE"
                                + " p.spu_id=?",
                        sku,
                        spu);
        return products.isEmpty() ? null : products.get(0);
    }

    private String invalid(Map<String, Object> p, int quantity) {
        if (p == null) return "PRODUCT_MISSING";
        if (p.get("sku_id") == null) return "SKU_MISSING";
        if (!p.get("spu_id").toString().equals(p.get("sku_spu_id").toString()))
            return "SKU_MISMATCH";
        if (!flag(p.get("published"))) return "UNPUBLISHED";
        if (fen(p) == null) return "PRICE_UNAVAILABLE";
        if (((Number) p.get("available_stock")).intValue() < quantity) return "INSUFFICIENT_STOCK";
        return null;
    }

    private BigInteger fen(Map<String, Object> p) {
        if (p.get("price_fen") == null && p.get("price") == null) return null;
        try {
            BigInteger value =
                    p.get("price_fen") == null
                            ? ((BigDecimal) p.get("price")).movePointRight(2).toBigIntegerExact()
                            : new BigInteger(p.get("price_fen").toString());
            return value.signum() > 0 ? value : null;
        } catch (ArithmeticException | ClassCastException | NumberFormatException e) {
            return null;
        }
    }

    private Quote quote(List<Item> all) {
        var selected = all.stream().filter(Item::selected).toList();
        BigInteger amount = BigInteger.ZERO;
        for (var item : selected) {
            if (!item.valid())
                throw conflict("Selected cart item is invalid: " + item.invalidReason());
            amount = amount.add(new BigInteger(item.subtotalFen()));
        }
        return new Quote("ORIGINAL_PRICE", amount.toString(), sum(selected, 0), selected);
    }

    private static String sum(List<Item> items, int mode) {
        BigInteger sum = BigInteger.ZERO;
        for (var item : items)
            if (mode == 0 || (mode == 1 && item.valid()) || (mode == 2 && item.selected()))
                sum = sum.add(BigInteger.valueOf(item.quantity()));
        return sum.toString();
    }

    private void memberLock(String member) {
        id(member);
        db.update(
                "INSERT INTO product_member_cart_lock(member_id) VALUES(?) ON DUPLICATE KEY UPDATE"
                        + " member_id=member_id",
                member);
    }

    private Map<String, Object> owned(String member, String item) {
        id(item);
        var rows =
                db.queryForList(
                        "SELECT * FROM product_member_cart_item WHERE member_id=? AND"
                                + " cart_item_id=?",
                        member,
                        item);
        if (rows.isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart item not found");
        return rows.get(0);
    }

    private static void validate(Change input) {
        if (input == null
                || input.action() == null
                || input.deliveryMethod() == null
                || input.quantity() < 1)
            throw bad("Action, positive integer quantity and delivery method required");
        if (input.action() == Action.ADD) {
            id(input.spuId());
            id(input.skuId());
            if (input.cartItemId() != null) throw bad("ADD cannot contain cartItemId");
        } else {
            id(input.cartItemId());
            if (input.spuId() != null || input.skuId() != null)
                throw bad("SET cannot change product identity");
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Cart serialization unavailable");
        }
    }

    private <T> T decode(Object value, TypeReference<T> type) {
        try {
            return json.readValue(value.toString(), type);
        } catch (JsonProcessingException | NullPointerException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Cart data unavailable");
        }
    }

    private com.fasterxml.jackson.databind.JsonNode tree(Object value) {
        return decode(value, new TypeReference<com.fasterxml.jackson.databind.JsonNode>() {});
    }

    private static boolean flag(Object v) {
        return Boolean.TRUE.equals(v) || (v instanceof Number n && n.intValue() == 1);
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }

    private static String id(String value) {
        try {
            return ProductActor.id(value);
        } catch (IllegalArgumentException e) {
            throw bad("Canonical positive ID required");
        }
    }

    public static ResponseStatusException bad(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
