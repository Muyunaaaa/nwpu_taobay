package com.nwpu.taobay.product.attribute;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.CatalogAudit;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;

@Service
@Profile("product-db")
public class ProductAttributes {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ProductIds ids;
    private final CatalogLock lock;
    private final CatalogAudit audit;

    public ProductAttributes(
            JdbcTemplate db,
            ObjectMapper json,
            ProductIds ids,
            CatalogLock lock,
            CatalogAudit audit) {
        this.db = db;
        this.json = json;
        this.ids = ids;
        this.lock = lock;
        this.audit = audit;
    }

    public record Input(String name, String description, List<String> values) {}

    public record Attribute(
            String attrId,
            String shopId,
            int attrType,
            String name,
            String description,
            List<String> values,
            Instant createdAt,
            Instant updatedAt) {}

    public record Page(List<Attribute> records, long total, int page, int size) {}

    @Transactional(readOnly = true)
    public Page page(ProductActor actor, String name, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw invalid("Valid pagination required");
        String filter = name == null ? "" : name;
        Long total =
                db.queryForObject(
                        "SELECT COUNT(*) FROM product_shop_attr WHERE shop_id=? AND"
                                + " LOCATE(?,name)>0",
                        Long.class,
                        actor.shopId(),
                        filter);
        var rows =
                db.query(
                        "SELECT * FROM product_shop_attr WHERE shop_id=? AND LOCATE(?,name)>0 ORDER"
                                + " BY attr_id LIMIT ? OFFSET ?",
                        this::map,
                        actor.shopId(),
                        filter,
                        size,
                        ((long) page - 1) * size);
        return new Page(rows, total == null ? 0 : total, page, size);
    }

    public List<Attribute> shopAttributes(ProductActor actor) {
        return shopAttributesForPlatform(actor.shopId());
    }

    /** Caller authorizes the platform operator for the explicit target shop. */
    public List<Attribute> shopAttributesForPlatform(String shopId) {
        id(shopId);
        return db.query(
                "SELECT * FROM product_shop_attr WHERE shop_id=? ORDER BY attr_id",
                this::map,
                shopId);
    }

    public Attribute get(ProductActor actor, String attrId) {
        id(attrId);
        var rows =
                db.query(
                        "SELECT * FROM product_shop_attr WHERE shop_id=? AND attr_id=?",
                        this::map,
                        actor.shopId(),
                        attrId);
        if (rows.isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attribute not found");
        return rows.get(0);
    }

    @Transactional
    public String create(ProductActor actor, Input input) {
        var valid = validate(input);
        String attrId = ids.next("attr");
        id(attrId);
        lock.acquire(actor.shopId());
        try {
            db.update(
                    "INSERT INTO product_shop_attr(attr_id,shop_id,name,description,values_json)"
                            + " VALUES(?,?,?,?,?)",
                    attrId,
                    actor.shopId(),
                    valid.name(),
                    valid.description(),
                    encode(valid.values()));
        } catch (DuplicateKeyException conflict) {
            throw conflict();
        }
        audit.write(actor, "ATTR_CREATE", attrId, valid);
        return attrId;
    }

    @Transactional
    public void update(ProductActor actor, String attrId, Input input) {
        id(attrId);
        var valid = validate(input);
        lock.acquire(actor.shopId());
        get(actor, attrId);
        try {
            // Existence was checked under the tenant lock; unchanged saves may affect zero rows.
            db.update(
                    "UPDATE product_shop_attr SET"
                            + " name=?,description=?,values_json=?,updated_at=CURRENT_TIMESTAMP(6)"
                            + " WHERE shop_id=? AND attr_id=?",
                    valid.name(),
                    valid.description(),
                    encode(valid.values()),
                    actor.shopId(),
                    attrId);
        } catch (DuplicateKeyException conflict) {
            throw conflict();
        }
        audit.write(actor, "ATTR_UPDATE", attrId, valid);
    }

    @Transactional
    public void delete(ProductActor actor, String attrId) {
        id(attrId);
        lock.acquire(actor.shopId());
        var before = get(actor, attrId);
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM product_spu_attr_reference r JOIN product_spu p ON"
                            + " p.spu_id=r.spu_id WHERE r.attr_source='MERCHANT' AND r.attr_id=?"
                            + " AND p.shop_id=?",
                        Long.class,
                        attrId,
                        actor.shopId())
                > 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Attribute is referenced by products");
        db.update(
                "DELETE FROM product_shop_attr WHERE shop_id=? AND attr_id=?",
                actor.shopId(),
                attrId);
        audit.write(actor, "ATTR_DELETE", attrId, before);
    }

    static Input validate(Input input) {
        if (input == null) throw invalid("Attribute required");
        text(input.name(), 20, true);
        text(input.description(), 30, false);
        if (input.values() == null || input.values().isEmpty())
            throw invalid("At least one attribute value required");
        var ordered = new LinkedHashSet<String>();
        for (String value : input.values()) {
            text(value, 20, true);
            // Requirements §3.4.3: re-adding a value removes its earlier occurrence and appends it.
            ordered.remove(value);
            ordered.add(value);
        }
        return new Input(input.name(), input.description(), List.copyOf(ordered));
    }

    static void id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}"))
            throw invalid("Positive string attribute ID required");
        try {
            Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw invalid("Positive string attribute ID required");
        }
    }

    private static void text(String value, int limit, boolean required) {
        if (value == null
                || value.codePointCount(0, value.length()) > limit
                || (required && value.isBlank())) {
            throw invalid("Invalid attribute text");
        }
    }

    private Attribute map(ResultSet row, int index) throws SQLException {
        try {
            return new Attribute(
                    row.getString("attr_id"),
                    row.getString("shop_id"),
                    0,
                    row.getString("name"),
                    row.getString("description"),
                    json.readValue(
                            row.getString("values_json"), new TypeReference<List<String>>() {}),
                    row.getTimestamp("created_at").toInstant(),
                    row.getTimestamp("updated_at").toInstant());
        } catch (JsonProcessingException failure) {
            throw new SQLException("Invalid stored attribute values", failure);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Attribute serialization unavailable");
        }
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT, "Attribute name already exists in this shop");
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
