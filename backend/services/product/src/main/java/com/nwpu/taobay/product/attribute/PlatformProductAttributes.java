package com.nwpu.taobay.product.attribute;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.CatalogAudit;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Platform attribute catalog, independent of merchant sales attributes. */
@Service
@Profile("product-db")
public class PlatformProductAttributes {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ProductIds ids;
    private final CatalogLock lock;
    private final CatalogAudit audit;

    public PlatformProductAttributes(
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

    public record Input(
            String name,
            String description,
            int attrType,
            int searchType,
            List<String> values,
            List<String> categoryIds,
            boolean required) {
        public Input(
                String name,
                String description,
                int attrType,
                int searchType,
                List<String> values,
                List<String> categoryIds) {
            this(name, description, attrType, searchType, values, categoryIds, false);
        }
    }

    public record Attribute(
            String attrId,
            String shopId,
            String name,
            String description,
            int attrType,
            int searchType,
            List<String> values,
            List<String> categoryIds,
            boolean required,
            Instant createdAt,
            Instant updatedAt) {}

    public record Page(List<Attribute> records, long total, int page, int size) {}

    @Transactional(readOnly = true)
    public Page page(String name, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw invalid("Valid pagination required");
        String filter = name == null ? "" : name;
        long total =
                db.queryForObject(
                        "SELECT COUNT(*) FROM product_platform_attr WHERE LOCATE(?,name)>0",
                        Long.class,
                        filter);
        var rows =
                db.query(
                        "SELECT * FROM product_platform_attr WHERE LOCATE(?,name)>0"
                                + " ORDER BY attr_id LIMIT ? OFFSET ?",
                        this::map,
                        filter,
                        size,
                        ((long) page - 1) * size);
        return new Page(withCategories(rows), total, page, size);
    }

    @Transactional(readOnly = true)
    public Attribute get(String attrId) {
        ProductAttributes.id(attrId);
        var rows =
                db.query("SELECT * FROM product_platform_attr WHERE attr_id=?", this::map, attrId);
        if (rows.isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Platform attribute not found");
        return withCategories(rows).get(0);
    }

    @Transactional(readOnly = true)
    public List<Attribute> byCategory(String categoryId, int attrType) {
        ProductAttributes.id(categoryId);
        type(attrType);
        requireCategory(categoryId);
        var rows =
                db.query(
                        "SELECT a.* FROM product_platform_attr a JOIN"
                                + " product_platform_attr_category c ON c.attr_id=a.attr_id WHERE"
                                + " c.category_id=? AND a.attr_type=? ORDER BY a.attr_id",
                        this::map,
                        categoryId,
                        attrType);
        return withCategories(rows);
    }

    @Transactional
    public String create(ProductPlatformActor actor, Input input) {
        var valid = validate(input);
        String attrId = ids.next("attr");
        ProductAttributes.id(attrId);
        lock.acquire("0");
        validateCategories(valid.categoryIds());
        db.update(
                "INSERT INTO"
                    + " product_platform_attr(attr_id,name,description,attr_type,search_type,values_json,required_flag)"
                    + " VALUES(?,?,?,?,?,?,?)",
                attrId,
                valid.name(),
                valid.description(),
                valid.attrType(),
                valid.searchType(),
                encode(valid.values()),
                valid.required());
        replaceCategories(attrId, valid.categoryIds());
        audit.writePlatform(actor.staffId(), "PLATFORM_ATTR_CREATE", attrId, valid);
        return attrId;
    }

    @Transactional
    public void update(ProductPlatformActor actor, String attrId, Input input) {
        ProductAttributes.id(attrId);
        var valid = validate(input);
        lock.acquire("0");
        get(attrId);
        validateCategories(valid.categoryIds());
        db.update(
                "UPDATE product_platform_attr SET"
                    + " name=?,description=?,attr_type=?,search_type=?,values_json=?,required_flag=?,updated_at=CURRENT_TIMESTAMP(6)"
                    + " WHERE attr_id=?",
                valid.name(),
                valid.description(),
                valid.attrType(),
                valid.searchType(),
                encode(valid.values()),
                valid.required(),
                attrId);
        replaceCategories(attrId, valid.categoryIds());
        audit.writePlatform(actor.staffId(), "PLATFORM_ATTR_UPDATE", attrId, valid);
    }

    @Transactional
    public void delete(ProductPlatformActor actor, String attrId) {
        ProductAttributes.id(attrId);
        lock.acquire("0");
        var before = get(attrId);
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM product_spu_attr_reference WHERE"
                            + " attr_source='PLATFORM' AND attr_id=?",
                        Long.class,
                        attrId)
                > 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Attribute is referenced by products");
        db.update("DELETE FROM product_platform_attr_category WHERE attr_id=?", attrId);
        db.update("DELETE FROM product_platform_attr WHERE attr_id=?", attrId);
        audit.writePlatform(actor.staffId(), "PLATFORM_ATTR_DELETE", attrId, before);
    }

    private void requireCategory(String id) {
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM product_category WHERE shop_id=0 AND category_id=?",
                        Integer.class,
                        id)
                == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Platform category not found");
    }

    private void validateCategories(List<String> categoryIds) {
        for (String id : categoryIds) requireCategory(id);
    }

    private void replaceCategories(String attrId, List<String> categories) {
        db.update("DELETE FROM product_platform_attr_category WHERE attr_id=?", attrId);
        for (int n = 0; n < categories.size(); n++)
            db.update(
                    "INSERT INTO"
                        + " product_platform_attr_category(attr_id,shop_id,category_id,sort_order)"
                        + " VALUES(?,0,?,?)",
                    attrId,
                    categories.get(n),
                    n);
    }

    static Input validate(Input input) {
        if (input == null) throw invalid("Attribute required");
        text(input.name(), 20, true);
        String description = input.description() == null ? "" : input.description();
        text(description, 30, false);
        type(input.attrType());
        type(input.searchType());
        if (input.attrType() == 0 && input.searchType() != 0)
            throw invalid("Search configuration is only available for basic attributes");
        if (input.attrType() == 0 && input.required())
            throw invalid("Required flag is only available for basic attributes");
        var values = new LinkedHashSet<String>();
        if (input.values() != null)
            for (String value : input.values()) {
                text(value, 20, true);
                if (!values.add(value)) throw invalid("Duplicate attribute value");
            }
        var categories = new LinkedHashSet<String>();
        if (input.categoryIds() != null)
            for (String category : input.categoryIds()) {
                ProductAttributes.id(category);
                categories.add(category);
            }
        // Platform requirements §3.5.4 only require values for searchable basic attributes.
        if (input.attrType() == 1 && categories.isEmpty())
            throw invalid("At least one platform category required");
        if (input.attrType() == 1 && input.searchType() == 1 && values.isEmpty())
            throw invalid("At least one attribute value required for searchable basic attributes");
        return new Input(
                input.name(),
                description,
                input.attrType(),
                input.searchType(),
                List.copyOf(values),
                List.copyOf(categories),
                input.required());
    }

    private static void type(int value) {
        if (value != 0 && value != 1) throw invalid("Attribute and search types must be 0 or 1");
    }

    private static void text(String value, int limit, boolean required) {
        if (value == null
                || value.codePointCount(0, value.length()) > limit
                || (required && value.isBlank())) throw invalid("Invalid attribute text");
    }

    private Attribute map(ResultSet row, int index) throws SQLException {
        try {
            String id = row.getString("attr_id");
            return new Attribute(
                    id,
                    "0",
                    row.getString("name"),
                    row.getString("description"),
                    row.getInt("attr_type"),
                    row.getInt("search_type"),
                    json.readValue(
                            row.getString("values_json"), new TypeReference<List<String>>() {}),
                    List.of(),
                    row.getBoolean("required_flag"),
                    row.getTimestamp("created_at").toInstant(),
                    row.getTimestamp("updated_at").toInstant());
        } catch (JsonProcessingException failure) {
            throw new SQLException("Invalid stored platform attribute values", failure);
        }
    }

    /** Load associations once per bounded batch, after the attribute ResultSet has closed. */
    private List<Attribute> withCategories(List<Attribute> attributes) {
        if (attributes.isEmpty()) return List.of();
        var categories = new HashMap<String, List<String>>();
        var named = new NamedParameterJdbcTemplate(db);
        for (int offset = 0; offset < attributes.size(); offset += 500) {
            var batch = attributes.subList(offset, Math.min(offset + 500, attributes.size()));
            var attrIds = batch.stream().map(Attribute::attrId).toList();
            named.query(
                    "SELECT attr_id,category_id FROM product_platform_attr_category WHERE attr_id"
                            + " IN (:ids) ORDER BY attr_id,sort_order,category_id",
                    Map.of("ids", attrIds),
                    (RowCallbackHandler)
                            row ->
                                    categories
                                            .computeIfAbsent(
                                                    row.getString("attr_id"),
                                                    ignored -> new ArrayList<>())
                                            .add(row.getString("category_id")));
        }
        return attributes.stream()
                .map(
                        attribute ->
                                new Attribute(
                                        attribute.attrId(),
                                        attribute.shopId(),
                                        attribute.name(),
                                        attribute.description(),
                                        attribute.attrType(),
                                        attribute.searchType(),
                                        attribute.values(),
                                        List.copyOf(
                                                categories.getOrDefault(
                                                        attribute.attrId(), List.of())),
                                        attribute.required(),
                                        attribute.createdAt(),
                                        attribute.updatedAt()))
                .toList();
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Attribute serialization unavailable", failure);
        }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
