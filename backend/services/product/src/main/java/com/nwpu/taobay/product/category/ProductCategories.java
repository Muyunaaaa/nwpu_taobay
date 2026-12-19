package com.nwpu.taobay.product.category;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.CatalogAudit;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

@Service
@Profile("product-db")
public class ProductCategories {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final CatalogLock lock;
    private final CatalogAudit audit;
    private final ProductIds ids;

    public ProductCategories(
            JdbcTemplate db,
            ObjectMapper json,
            CatalogLock lock,
            CatalogAudit audit,
            ProductIds ids) {
        this.db = db;
        this.json = json;
        this.lock = lock;
        this.audit = audit;
        this.ids = ids;
    }

    /** Status and level are server-managed and cannot be changed through category editing. */
    public record CategoryInput(
            String parentId, String name, String image, String icon, int sortOrder) {}

    public record Category(
            String categoryId,
            String shopId,
            String parentId,
            String name,
            String image,
            String icon,
            int sortOrder,
            int status,
            int level,
            List<String> path,
            int effectiveStatus) {}

    public record CategoryTree(Category category, List<CategoryTree> children) {}

    public record CategoryPage(List<Category> records, long total, int page, int size) {}

    // Supplemental technical bound keeps nested HTTP serialization and traversal bounded.
    private static final int MAX_SHOP_DEPTH = 32;
    private static final String SELECT_CATEGORY = "SELECT c.* FROM product_category c";

    private RowMapper<Category> categoryRow() {
        return (r, n) ->
                new Category(
                        r.getString("category_id"),
                        r.getString("shop_id"),
                        r.getString("parent_id") == null ? "0" : r.getString("parent_id"),
                        r.getString("name"),
                        r.getString("image"),
                        r.getString("icon"),
                        r.getInt("sort_order"),
                        r.getInt("status"),
                        r.getInt("level"),
                        readPath(r.getString("path")),
                        r.getInt("status"));
    }

    private List<String> readPath(String path) {
        try {
            return json.readValue(path, new TypeReference<List<String>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid stored category path", e);
        }
    }

    public static String id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}"))
            throw invalid("Invalid category ID");
        try {
            Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw invalid("Invalid category ID");
        }
        return value;
    }

    private static String parent(String value) {
        return value == null || value.equals("0") ? null : id(value);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(BAD_REQUEST, message);
    }

    private static void validate(CategoryInput input) {
        parent(input.parentId());
        text(input.name(), 255, true, "name");
        text(input.image(), 2048, true, "image");
        text(input.icon(), 2048, false, "icon");
        if (input.sortOrder() < 0) throw invalid("Sort must be nonnegative");
    }

    private static void text(String value, int limit, boolean required, String field) {
        if ((required && (value == null || value.isBlank()))
                || (value != null && value.codePointCount(0, value.length()) > limit))
            throw invalid("Invalid category " + field);
    }

    private Category get(String shop, String id) {
        var rows =
                db.query(
                        SELECT_CATEGORY + " WHERE c.shop_id=? AND c.category_id=?",
                        categoryRow(),
                        shop,
                        id);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "Category not found");
        return effective(shop, rows).get(0);
    }

    @Transactional(readOnly = true)
    public Category find(ProductActor actor, String categoryId) {
        return get(actor.shopId(), id(categoryId));
    }

    @Transactional(readOnly = true)
    public List<CategoryTree> shopCategories(ProductActor actor) {
        return tree(actor.shopId());
    }

    @Transactional(readOnly = true)
    public List<CategoryTree> shopCategoriesForPlatform(String shopId) {
        return tree(id(shopId));
    }

    @Transactional(readOnly = true)
    public List<CategoryTree> platformCategories() {
        return tree("0");
    }

    private List<CategoryTree> tree(String shop) {
        var rows =
                db.query(
                        SELECT_CATEGORY + " WHERE c.shop_id=? ORDER BY c.sort_order,c.category_id",
                        categoryRow(),
                        shop);
        var children = new HashMap<String, List<Category>>();
        for (var row : rows)
            children.computeIfAbsent(row.parentId(), ignored -> new ArrayList<>()).add(row);
        return subtrees("0", children, 1, 0);
    }

    private static Category withEffective(Category category, int effective) {
        return new Category(
                category.categoryId(),
                category.shopId(),
                category.parentId(),
                category.name(),
                category.image(),
                category.icon(),
                category.sortOrder(),
                category.status(),
                category.level(),
                category.path(),
                effective);
    }

    private List<CategoryTree> subtrees(
            String parent, Map<String, List<Category>> children, int ancestorStatus, int depth) {
        if (depth >= MAX_SHOP_DEPTH && !children.getOrDefault(parent, List.of()).isEmpty())
            throw new ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Stored category depth exceeds technical limit");
        return children.getOrDefault(parent, List.of()).stream()
                .map(
                        c -> {
                            int effective = ancestorStatus * c.status();
                            return new CategoryTree(
                                    withEffective(c, effective),
                                    subtrees(c.categoryId(), children, effective, depth + 1));
                        })
                .toList();
    }

    private List<Category> effective(String shop, List<Category> selected) {
        if (selected.isEmpty()) return List.of();
        var ancestorIds = new HashSet<String>();
        for (var category : selected) ancestorIds.addAll(category.path());
        var disabled = new HashSet<String>();
        var ancestors = new ArrayList<>(ancestorIds);
        var named = new NamedParameterJdbcTemplate(db);
        for (int offset = 0; offset < ancestors.size(); offset += 500) {
            disabled.addAll(
                    named.queryForList(
                            "SELECT category_id FROM product_category WHERE shop_id=:shop AND"
                                    + " category_id IN (:ids) AND status=0",
                            Map.of(
                                    "shop",
                                    shop,
                                    "ids",
                                    ancestors.subList(
                                            offset, Math.min(offset + 500, ancestors.size()))),
                            String.class));
        }
        return selected.stream()
                .map(c -> withEffective(c, c.path().stream().anyMatch(disabled::contains) ? 0 : 1))
                .toList();
    }

    @Transactional(readOnly = true)
    public CategoryPage children(
            ProductActor actor, String parentId, boolean platform, int page, int size) {
        return childrenIn(platform ? "0" : actor.shopId(), parentId, page, size);
    }

    @Transactional(readOnly = true)
    public CategoryPage platformChildren(String parentId, int page, int size) {
        return childrenIn("0", parentId, page, size);
    }

    private CategoryPage childrenIn(String shop, String parentId, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw invalid("Invalid pagination");
        String parent = parent(parentId);
        if (parent != null) get(shop, parent);
        long total =
                db.queryForObject(
                        "SELECT COUNT(*) FROM product_category WHERE shop_id=? AND parent_id <=> ?",
                        Long.class,
                        shop,
                        parent);
        var rows =
                db.query(
                        SELECT_CATEGORY
                                + " WHERE c.shop_id=? AND c.parent_id <=> ? ORDER BY"
                                + " c.sort_order,c.category_id LIMIT ? OFFSET ?",
                        categoryRow(),
                        shop,
                        parent,
                        size,
                        (long) (page - 1) * size);
        return new CategoryPage(effective(shop, rows), total, page, size);
    }

    private List<String> hierarchy(String shop, String parentId, String categoryId) {
        var path = new ArrayList<String>();
        if (parentId != null) {
            if (parentId.equals(categoryId)) throw invalid("Category cannot parent itself");
            var parent = get(shop, parentId);
            if (parent.path().contains(categoryId))
                throw invalid("Category cannot move beneath a descendant");
            path.addAll(parent.path());
        }
        path.add(categoryId);
        if (path.size() > MAX_SHOP_DEPTH)
            throw invalid("Categories have at most 32 levels (technical limit)");
        return path;
    }

    private String pathJson(List<String> path) {
        try {
            return json.writeValueAsString(path);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public Category create(ProductActor actor, CategoryInput input) {
        validate(input);
        String categoryId = id(ids.next("category"));
        lock.acquire(actor.shopId());
        return insert(
                actor.shopId(),
                categoryId,
                input,
                (category) -> audit.write(actor, "CATEGORY_CREATE", categoryId, category));
    }

    private Category insert(
            String shop,
            String categoryId,
            CategoryInput input,
            java.util.function.Consumer<Category> auditing) {
        String parent = parent(input.parentId());
        var path = hierarchy(shop, parent, categoryId);
        if (shop.equals("0") && path.size() > 3)
            throw invalid("Platform categories have at most three levels");
        db.update(
                "INSERT INTO"
                    + " product_category(category_id,shop_id,parent_id,name,image,icon,sort_order,status,level,path)"
                    + " VALUES (?,?,?,?,?,?,?,1,?,?)",
                categoryId,
                shop,
                parent,
                input.name(),
                input.image(),
                input.icon() == null ? "" : input.icon(),
                input.sortOrder(),
                path.size() - 1,
                pathJson(path));
        var category = get(shop, categoryId);
        auditing.accept(category);
        return category;
    }

    @Transactional
    public Category update(ProductActor actor, String categoryId, CategoryInput input) {
        return updateIn(
                actor.shopId(),
                categoryId,
                input,
                detail -> audit.write(actor, "CATEGORY_UPDATE", categoryId, detail));
    }

    @Transactional
    public Category updatePlatform(
            ProductPlatformActor actor, String categoryId, CategoryInput input) {
        return updateIn(
                "0",
                categoryId,
                input,
                detail ->
                        audit.writePlatform(
                                actor.staffId(), "PLATFORM_CATEGORY_UPDATE", categoryId, detail));
    }

    private Category updateIn(
            String shop,
            String categoryId,
            CategoryInput input,
            java.util.function.Consumer<Object> auditing) {
        id(categoryId);
        validate(input);
        lock.acquire(shop);
        var before = get(shop, categoryId);
        String parent = parent(input.parentId());
        if (!before.parentId().equals(parent == null ? "0" : parent)
                && childCount(shop, categoryId) > 0)
            throw new ResponseStatusException(CONFLICT, "Cannot move a category with children");
        var path = hierarchy(shop, parent, categoryId);
        if (shop.equals("0") && path.size() > 3)
            throw invalid("Platform categories have at most three levels");
        db.update(
                "UPDATE product_category SET"
                    + " parent_id=?,name=?,image=?,icon=?,sort_order=?,level=?,path=?,updated_at=CURRENT_TIMESTAMP(6)"
                    + " WHERE shop_id=? AND category_id=?",
                parent,
                input.name(),
                input.image(),
                input.icon() == null ? "" : input.icon(),
                input.sortOrder(),
                path.size() - 1,
                pathJson(path),
                shop,
                categoryId);
        var after = get(shop, categoryId);
        int unpublished = after.effectiveStatus() == 0 ? unpublish(shop, categoryId) : 0;
        auditing.accept(
                Map.of("before", before, "after", after, "unpublishedProducts", unpublished));
        return after;
    }

    private int childCount(String shop, String categoryId) {
        return db.queryForObject(
                "SELECT COUNT(*) FROM product_category WHERE shop_id=? AND parent_id=?",
                Integer.class,
                shop,
                categoryId);
    }

    @Transactional
    public void delete(ProductActor actor, String categoryId) {
        id(categoryId);
        lock.acquire(actor.shopId());
        var before = get(actor.shopId(), categoryId);
        if (childCount(actor.shopId(), categoryId) > 0)
            throw new ResponseStatusException(CONFLICT, "Category has children");
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM product_spu WHERE shop_id=? AND shop_category_id=?",
                        Long.class,
                        actor.shopId(),
                        categoryId)
                > 0) throw new ResponseStatusException(CONFLICT, "Category is used by products");
        db.update(
                "DELETE FROM product_category WHERE shop_id=? AND category_id=?",
                actor.shopId(),
                categoryId);
        audit.write(actor, "CATEGORY_DELETE", categoryId, before);
    }

    @Transactional
    public Category status(ProductActor actor, String categoryId, int status) {
        id(categoryId);
        if (status != 0 && status != 1) throw invalid("Status must be 0 or 1");
        lock.acquire(actor.shopId());
        var before = get(actor.shopId(), categoryId);
        db.update(
                "UPDATE product_category SET status=?,updated_at=CURRENT_TIMESTAMP(6) WHERE"
                        + " shop_id=? AND category_id=?",
                status,
                actor.shopId(),
                categoryId);
        int unpublished = status == 0 ? unpublish(actor.shopId(), categoryId) : 0;
        var after = get(actor.shopId(), categoryId);
        audit.write(
                actor,
                "CATEGORY_STATUS",
                categoryId,
                Map.of("before", before, "after", after, "unpublishedProducts", unpublished));
        return after;
    }

    @Transactional(readOnly = true)
    public Category findPlatform(String categoryId) {
        return get("0", id(categoryId));
    }

    @Transactional
    public Category createPlatform(ProductPlatformActor actor, CategoryInput input) {
        return provisionPlatform(actor.staffId(), input);
    }

    @Transactional
    public void deletePlatform(ProductPlatformActor actor, String categoryId) {
        id(categoryId);
        lock.acquire("0");
        var before = get("0", categoryId);
        if (childCount("0", categoryId) > 0)
            throw new ResponseStatusException(CONFLICT, "Category has children");
        if (db.queryForObject(
                                "SELECT COUNT(*) FROM product_spu WHERE platform_category_id=?",
                                Long.class,
                                categoryId)
                        > 0
                || db.queryForObject(
                                "SELECT COUNT(*) FROM product_platform_attr_category WHERE"
                                    + " category_id=?",
                                Long.class,
                                categoryId)
                        > 0
                || db.queryForObject(
                                "SELECT COUNT(*) FROM product_brand_category WHERE category_id=?",
                                Long.class,
                                categoryId)
                        > 0) throw new ResponseStatusException(CONFLICT, "Category is referenced");
        db.update("DELETE FROM product_category WHERE shop_id=0 AND category_id=?", categoryId);
        audit.writePlatform(actor.staffId(), "PLATFORM_CATEGORY_DELETE", categoryId, before);
    }

    @Transactional
    public Category statusPlatform(ProductPlatformActor actor, String categoryId, int status) {
        id(categoryId);
        if (status != 0 && status != 1) throw invalid("Status must be 0 or 1");
        lock.acquire("0");
        var before = get("0", categoryId);
        db.update(
                "UPDATE product_category SET status=?,updated_at=CURRENT_TIMESTAMP(6) WHERE"
                    + " shop_id=0 AND category_id=?",
                status,
                categoryId);
        int unpublished = status == 0 ? unpublish("0", categoryId) : 0;
        var after = get("0", categoryId);
        audit.writePlatform(
                actor.staffId(),
                "PLATFORM_CATEGORY_STATUS",
                categoryId,
                Map.of("before", before, "after", after, "unpublishedProducts", unpublished));
        return after;
    }

    private int unpublish(String shop, String ancestorId) {
        // Platform categories bind products across shops; shop categories remain tenant scoped.
        if (shop.equals("0"))
            return db.update(
                    """
                    UPDATE product_spu p JOIN product_category c
                      ON c.shop_id=0 AND c.category_id=p.platform_category_id
                    SET p.published=FALSE
                    WHERE p.published=TRUE AND JSON_CONTAINS(c.path, JSON_QUOTE(?))
                    """,
                    ancestorId);
        return db.update(
                """
                UPDATE product_spu p JOIN product_category c
                  ON c.shop_id=p.shop_id AND c.category_id=p.shop_category_id
                SET p.published=FALSE
                WHERE p.shop_id=? AND p.published=TRUE
                  AND JSON_CONTAINS(c.path, JSON_QUOTE(?))
                """,
                shop,
                ancestorId);
    }

    /** Trusted administrative seam; operator authentication and authorization are caller duties. */
    @Transactional
    public Category provisionPlatform(String operatorId, CategoryInput input) {
        id(operatorId);
        validate(input);
        String categoryId = id(ids.next("category"));
        lock.acquire("0");
        return insert(
                "0",
                categoryId,
                input,
                category ->
                        audit.writePlatform(
                                operatorId, "PLATFORM_CATEGORY_CREATE", categoryId, category));
    }
}
