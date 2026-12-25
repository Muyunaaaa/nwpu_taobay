package com.nwpu.taobay.product.brand;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.CatalogAudit;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@Service
@Profile("product-db")
public class ProductBrands {
    private final JdbcTemplate db;
    private final ProductIds ids;
    private final CatalogLock lock;
    private final CatalogAudit audit;
    private final ObjectMapper json;

    public ProductBrands(
            JdbcTemplate db,
            ProductIds ids,
            CatalogLock lock,
            CatalogAudit audit,
            ObjectMapper json) {
        this.db = db;
        this.ids = ids;
        this.lock = lock;
        this.audit = audit;
        this.json = json;
    }

    public record Input(
            String name,
            String description,
            String logo,
            String firstLetter,
            int sortOrder,
            List<String> categoryIds) {}

    public record Brand(
            String brandId,
            String name,
            String description,
            String logo,
            String firstLetter,
            int sortOrder,
            int status,
            List<String> categoryIds,
            Instant createdAt,
            Instant updatedAt) {}

    public record Page(List<Brand> records, long total, int page, int size) {}

    @Transactional(readOnly = true)
    public Brand get(String brandId) {
        id(brandId);
        var rows = db.query("SELECT * FROM product_brand WHERE brand_id=?", this::row, brandId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return withCategories(rows).get(0);
    }

    @Transactional(readOnly = true)
    public Page page(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw invalid("Valid pagination required");
        long total = db.queryForObject("SELECT COUNT(*) FROM product_brand", Long.class);
        var records =
                db.query(
                        "SELECT * FROM product_brand ORDER BY sort_order,brand_id LIMIT ? OFFSET ?",
                        this::row,
                        size,
                        (long) (page - 1) * size);
        return new Page(withCategories(records), total, page, size);
    }

    @Transactional(readOnly = true)
    public List<Brand> listByCategory(String categoryId) {
        id(categoryId);
        category(categoryId);
        return withCategories(
                db.query(
                        "SELECT b.* FROM product_brand b JOIN product_brand_category c ON"
                            + " c.brand_id=b.brand_id WHERE c.category_id=? AND b.status=1 ORDER BY"
                            + " b.sort_order,b.brand_id",
                        this::row,
                        categoryId));
    }

    @Transactional
    public String create(ProductPlatformActor actor, Input input) {
        var value = validate(input);
        String brandId = ids.next("brand");
        lock.acquire("0");
        categories(value.categoryIds());
        db.update(
                "INSERT INTO product_brand(brand_id,name,description,logo,first_letter,sort_order)"
                        + " VALUES(?,?,?,?,?,?)",
                brandId,
                value.name(),
                value.description(),
                value.logo(),
                value.firstLetter(),
                value.sortOrder());
        replace(brandId, value.categoryIds());
        audit.writePlatform(actor.staffId(), "BRAND_CREATE", brandId, value);
        return brandId;
    }

    @Transactional
    public void update(ProductPlatformActor actor, String brandId, Input input) {
        id(brandId);
        var value = validate(input);
        lock.acquire("0");
        get(brandId);
        categories(value.categoryIds());
        db.update(
                "UPDATE product_brand SET"
                    + " name=?,description=?,logo=?,first_letter=?,sort_order=?,updated_at=CURRENT_TIMESTAMP(6)"
                    + " WHERE brand_id=?",
                value.name(),
                value.description(),
                value.logo(),
                value.firstLetter(),
                value.sortOrder(),
                brandId);
        replace(brandId, value.categoryIds());
        audit.writePlatform(actor.staffId(), "BRAND_UPDATE", brandId, value);
    }

    @Transactional
    public Brand toggle(ProductPlatformActor actor, String brandId, String idempotencyKey) {
        id(brandId);
        key(idempotencyKey);
        lock.acquire("0");
        var prior =
                db.queryForList(
                        "SELECT brand_id,response_json FROM product_brand_status_request WHERE"
                                + " staff_id=? AND request_key=?",
                        actor.staffId(),
                        idempotencyKey);
        if (!prior.isEmpty()) {
            var saved = prior.get(0);
            if (!brandId.equals(saved.get("brand_id").toString()))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Idempotency key already used for another brand");
            try {
                return json.readValue(saved.get("response_json").toString(), Brand.class);
            } catch (JsonProcessingException failure) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "Stored brand response unavailable");
            }
        }
        get(brandId);
        db.update(
                "UPDATE product_brand SET status=1-status,updated_at=CURRENT_TIMESTAMP(6) WHERE"
                        + " brand_id=?",
                brandId);
        Brand result = get(brandId);
        audit.writePlatform(
                actor.staffId(),
                "BRAND_STATUS",
                brandId,
                java.util.Map.of("status", result.status()));
        try {
            db.update(
                    "INSERT INTO"
                        + " product_brand_status_request(staff_id,request_key,brand_id,response_json)"
                        + " VALUES(?,?,?,?)",
                    actor.staffId(),
                    idempotencyKey,
                    brandId,
                    json.writeValueAsString(result));
        } catch (JsonProcessingException failure) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Brand response serialization unavailable");
        }
        return result;
    }

    @Transactional
    public void delete(ProductPlatformActor actor, String brandId) {
        id(brandId);
        lock.acquire("0");
        get(brandId);
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM product_spu WHERE brand_id=?", Long.class, brandId)
                > 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Brand is referenced by products");
        db.update("DELETE FROM product_brand_category WHERE brand_id=?", brandId);
        db.update("DELETE FROM product_brand WHERE brand_id=?", brandId);
        audit.writePlatform(
                actor.staffId(), "BRAND_DELETE", brandId, java.util.Map.of("brandId", brandId));
    }

    private void replace(String id, List<String> categories) {
        db.update("DELETE FROM product_brand_category WHERE brand_id=?", id);
        for (String category : categories)
            db.update(
                    "INSERT INTO product_brand_category(brand_id,shop_id,category_id)"
                            + " VALUES(?,0,?)",
                    id,
                    category);
    }

    private void categories(List<String> ids) {
        for (String id : ids) category(id);
    }

    private void category(String categoryId) {
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM product_category WHERE shop_id=0 AND category_id=?",
                        Integer.class,
                        categoryId)
                == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Platform category not found");
    }

    private Brand row(ResultSet rs, int index) throws SQLException {
        String id = rs.getString("brand_id");
        return new Brand(
                id,
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("logo"),
                rs.getString("first_letter"),
                rs.getInt("sort_order"),
                rs.getInt("status"),
                List.of(),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private List<Brand> withCategories(List<Brand> rows) {
        if (rows.isEmpty()) return rows;
        Map<String, List<String>> links = new HashMap<>();
        for (int offset = 0; offset < rows.size(); offset += 500) {
            var chunk = rows.subList(offset, Math.min(offset + 500, rows.size()));
            String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
            db.query(
                    "SELECT brand_id,category_id FROM product_brand_category WHERE brand_id IN ("
                            + placeholders
                            + ") ORDER BY brand_id,category_id",
                    (org.springframework.jdbc.core.RowCallbackHandler)
                            rs ->
                                    links.computeIfAbsent(
                                                    rs.getString("brand_id"),
                                                    ignored -> new ArrayList<>())
                                            .add(rs.getString("category_id")),
                    chunk.stream().map(Brand::brandId).toArray());
        }
        return rows.stream()
                .map(
                        b ->
                                new Brand(
                                        b.brandId(),
                                        b.name(),
                                        b.description(),
                                        b.logo(),
                                        b.firstLetter(),
                                        b.sortOrder(),
                                        b.status(),
                                        List.copyOf(links.getOrDefault(b.brandId(), List.of())),
                                        b.createdAt(),
                                        b.updatedAt()))
                .toList();
    }

    public static String key(String key) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}"))
            throw invalid("Valid Idempotency-Key required");
        return key;
    }

    private static Input validate(Input input) {
        if (input == null
                || input.name() == null
                || input.name().isBlank()
                || input.logo() == null
                || input.logo().isBlank()
                || input.description() == null
                || input.description().codePointCount(0, input.description().length()) > 30
                || input.firstLetter() == null
                || !input.firstLetter().matches("[A-Z]")
                || input.sortOrder() < 0
                || input.categoryIds() == null) throw invalid("Invalid brand fields");
        var categories = new LinkedHashSet<String>();
        for (String category : input.categoryIds()) categories.add(id(category));
        return new Input(
                input.name(),
                input.description(),
                input.logo(),
                input.firstLetter(),
                input.sortOrder(),
                List.copyOf(categories));
    }

    private static String id(String value) {
        try {
            return ProductActor.id(value);
        } catch (IllegalArgumentException failure) {
            throw invalid("Canonical positive ID required");
        }
    }

    public static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
