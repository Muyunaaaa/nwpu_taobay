package com.nwpu.taobay.product.publication;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.CatalogAudit;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;

/** Merchant publication writes under the same global→shop lock order as catalog invalidation. */
@Service
@Profile("product-db")
public class ProductPublication {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ProductIds ids;
    private final CatalogLock lock;
    private final CatalogAudit audit;
    private final TransactionTemplate preflight;

    public ProductPublication(
            JdbcTemplate db,
            ObjectMapper json,
            ProductIds ids,
            CatalogLock lock,
            CatalogAudit audit,
            PlatformTransactionManager transactions) {
        this.db = db;
        this.json = json;
        this.ids = ids;
        this.lock = lock;
        this.audit = audit;
        this.preflight = new TransactionTemplate(transactions);
        this.preflight.setReadOnly(true);
        this.preflight.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public record Basic(String attrId, String value) {}

    public record Value(String value, String image) {}

    public record Axis(String attrId, List<Value> values) {}

    public record SkuInput(
            String skuId,
            Map<String, String> specs,
            BigDecimal price,
            BigDecimal marketPrice,
            int stock) {}

    public record Input(
            String name,
            String sellingPoints,
            String platformCategoryId,
            String shopCategoryId,
            String brandId,
            Integer sortOrder,
            String mainImage,
            List<String> carouselImages,
            String description,
            List<Basic> basicAttributes,
            List<Axis> salesAttributes,
            List<SkuInput> skus) {}

    public record BasicSnapshot(String attrId, String name, String value) {}

    public record AxisSnapshot(String attrId, String source, String name, List<Value> values) {}

    public record Sku(
            String skuId,
            Map<String, String> specs,
            BigDecimal price,
            BigDecimal marketPrice,
            String priceFen,
            String marketPriceFen,
            int stock) {}

    public record Detail(
            String spuId,
            String shopId,
            String name,
            String sellingPoints,
            String platformCategoryId,
            String shopCategoryId,
            String brandId,
            Integer sortOrder,
            String mainImage,
            List<String> carouselImages,
            String description,
            boolean published,
            String totalStock,
            List<BasicSnapshot> basicAttributes,
            List<AxisSnapshot> salesAttributes,
            List<Sku> skus) {}

    private record Reference(String id, String source) {}

    private record AxisIdentity(String id, String source) {}

    private record Resolved(
            List<BasicSnapshot> basic, List<AxisSnapshot> axes, List<Reference> refs) {}

    private record StoredSku(
            String id,
            Map<String, String> namedSpecs,
            BigDecimal price,
            long fen,
            Long marketFen,
            int stock) {}

    @Transactional
    public String create(ProductActor actor, Input input) {
        validate(input, false);
        String spuId = ids.next("spu");
        var skuIds = allocate(input);
        lock.acquire("0");
        lock.acquire(actor.shopId());
        var resolved = resolve(actor.shopId(), input, true);
        var skus = skus(input, resolved, skuIds, Map.of(), List.of());
        long total = total(skus);
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,shop_id,name,selling_points,platform_category_id,shop_category_id,brand_id,sort_order,main_image,thumbnails,detail_images,description,published,total_stock,basic_attributes,sales_attributes,created_at,updated_at)"
                    + " VALUES(?,?,?,?,?,?,?,?,?,?,JSON_ARRAY(),?,TRUE,?,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))",
                spuId,
                actor.shopId(),
                input.name(),
                input.sellingPoints(),
                input.platformCategoryId(),
                input.shopCategoryId(),
                input.brandId(),
                input.sortOrder(),
                input.mainImage(),
                encode(input.carouselImages()),
                text(input.description()),
                total,
                encode(resolved.basic()),
                encode(resolved.axes()));
        writeSkus(spuId, skus);
        references(spuId, resolved);
        audit.write(
                actor,
                "SPU_CREATE",
                spuId,
                Map.of(
                        "skuIds",
                        skus.stream().map(StoredSku::id).toList(),
                        "totalStock",
                        Long.toString(total)));
        return spuId;
    }

    @Transactional
    public void update(ProductActor actor, String spuId, Input input) {
        id(spuId);
        // Keep the precheck outside this transaction's snapshot and directory locks.
        validate(input, true);
        preflight.execute(status -> get(actor, spuId));
        var skuIds = allocate(input);
        lock.acquire("0");
        lock.acquire(actor.shopId());
        var before = get(actor, spuId);
        var existing = new HashMap<String, Sku>();
        before.skus().forEach(s -> existing.put(s.skuId(), s));
        var resolved = resolve(actor.shopId(), input, before.published());
        var skus = skus(input, resolved, skuIds, existing, before.salesAttributes());
        long total = total(skus);
        db.update(
                "UPDATE product_spu SET"
                    + " name=?,selling_points=?,platform_category_id=?,shop_category_id=?,brand_id=?,sort_order=?,main_image=?,thumbnails=?,description=?,total_stock=?,basic_attributes=?,sales_attributes=?,content_revision=content_revision+1,updated_at=CURRENT_TIMESTAMP(6)"
                    + " WHERE spu_id=? AND shop_id=?",
                input.name(),
                input.sellingPoints(),
                input.platformCategoryId(),
                input.shopCategoryId(),
                input.brandId(),
                input.sortOrder(),
                input.mainImage(),
                encode(input.carouselImages()),
                text(input.description()),
                total,
                encode(resolved.basic()),
                encode(resolved.axes()),
                spuId,
                actor.shopId());
        // Preserve retained SKU rows for future order references; delete only omitted combinations.
        var retained = new HashSet<String>();
        for (var sku : skus) retained.add(sku.id());
        for (String oldId : existing.keySet())
            if (!retained.contains(oldId)) {
                try {
                    int removed = db.update(
                            "DELETE FROM product_sku WHERE sku_id=? AND spu_id=? AND locked_stock=0",
                            oldId, spuId);
                    if (removed != 1)
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT, "Reserved SKU cannot be removed");
                } catch (DataIntegrityViolationException e) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT, "Referenced SKU cannot be removed", e);
                }
            }
        for (var sku : skus) {
            if (existing.containsKey(sku.id()))
                db.update(
                        "UPDATE product_sku SET"
                            + " specs=?,price=?,price_fen=?,market_price_fen=?,available_stock=?-locked_stock"
                            + " WHERE sku_id=? AND spu_id=?",
                        encode(sku.namedSpecs()),
                        sku.price(),
                        sku.fen(),
                        sku.marketFen(),
                        sku.stock(),
                        sku.id(),
                        spuId);
            else writeSkus(spuId, List.of(sku));
        }
        references(spuId, resolved);
        audit.write(
                actor,
                "SPU_UPDATE",
                spuId,
                Map.of(
                        "skuIds",
                        skus.stream().map(StoredSku::id).toList(),
                        "totalStock",
                        Long.toString(total)));
    }

    @Transactional(readOnly = true)
    public Detail get(ProductActor actor, String spuId) {
        return readOwned(actor.shopId(), spuId);
    }

    private Detail readOwned(String shopId, String spuId) {
        id(spuId);
        var products =
                db.queryForList(
                        "SELECT * FROM product_spu WHERE spu_id=? AND shop_id=?", spuId, shopId);
        if (products.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var p = products.get(0);
        if (p.get("basic_attributes") == null || p.get("sales_attributes") == null)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Legacy publication metadata requires migration");
        List<BasicSnapshot> basic =
                decode(p.get("basic_attributes"), new TypeReference<>() {}, List.of());
        List<AxisSnapshot> axes =
                decode(p.get("sales_attributes"), new TypeReference<>() {}, List.of());
        var skuRows =
                db.queryForList(
                        "SELECT s.*, available_stock + locked_stock AS on_hand"
                                + " FROM product_sku s WHERE spu_id=? ORDER BY sku_id", spuId);
        var result = new ArrayList<Sku>();
        for (var row : skuRows) {
            Map<String, String> named =
                    decode(row.get("specs"), new TypeReference<>() {}, Map.of());
            var specs = new LinkedHashMap<String, String>();
            if (named.size() != axes.size()) throw migrationRequired();
            for (var axis : axes) {
                String value = named.get(axis.name());
                if (value == null
                        || specs.putIfAbsent(axis.attrId(), value) != null
                        || axis.values().stream().noneMatch(v -> v.value().equals(value)))
                    throw migrationRequired();
            }
            BigDecimal price = (BigDecimal) row.get("price");
            Long fen =
                    row.get("price_fen") == null
                            ? null
                            : ((Number) row.get("price_fen")).longValue();
            Long market =
                    row.get("market_price_fen") == null
                            ? null
                            : ((Number) row.get("market_price_fen")).longValue();
            result.add(
                    new Sku(
                            row.get("sku_id").toString(),
                            specs,
                            price,
                            market == null ? null : BigDecimal.valueOf(market, 2),
                            fen == null ? null : fen.toString(),
                            market == null ? null : market.toString(),
                            ((Number) row.get("on_hand")).intValue()));
        }
        return new Detail(
                spuId,
                shopId,
                (String) p.get("name"),
                (String) p.get("selling_points"),
                string(p.get("platform_category_id")),
                string(p.get("shop_category_id")),
                string(p.get("brand_id")),
                p.get("sort_order") == null ? null : ((Number) p.get("sort_order")).intValue(),
                (String) p.get("main_image"),
                decode(p.get("thumbnails"), new TypeReference<>() {}, List.of()),
                (String) p.get("description"),
                Boolean.TRUE.equals(p.get("published"))
                        || (p.get("published") instanceof Number n && n.intValue() == 1),
                string(p.get("total_stock")),
                basic,
                axes,
                result);
    }

    /** Trusted read-only validation under the caller's catalog locks; never allocates IDs. */
    public void requirePublishable(String shopId, String spuId) {
        if (shopId == null)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Product ownership requires migration");
        try {
            var detail = readOwned(shopId, spuId);
            var input =
                    new Input(
                            detail.name(),
                            detail.sellingPoints(),
                            detail.platformCategoryId(),
                            detail.shopCategoryId(),
                            detail.brandId(),
                            detail.sortOrder(),
                            detail.mainImage(),
                            detail.carouselImages(),
                            detail.description(),
                            detail.basicAttributes().stream()
                                    .map(b -> new Basic(b.attrId(), b.value()))
                                    .toList(),
                            detail.salesAttributes().stream()
                                    .map(a -> new Axis(a.attrId(), a.values()))
                                    .toList(),
                            detail.skus().stream()
                                    .map(
                                            s ->
                                                    new SkuInput(
                                                            s.skuId(),
                                                            s.specs(),
                                                            s.price(),
                                                            s.marketPrice(),
                                                            s.stock()))
                                    .toList());
            validate(input, true);
            var resolved = resolve(shopId, input, true);
            var existing = new HashMap<String, Sku>();
            for (var sku : detail.skus()) {
                if (sku.priceFen() == null
                        || !Long.toString(money(sku.price(), false)).equals(sku.priceFen()))
                    throw invalid("SKU exact price metadata requires migration");
                existing.put(sku.skuId(), sku);
            }
            long total =
                    total(
                            skus(
                                    input,
                                    resolved,
                                    detail.skus().stream().map(Sku::skuId).toList(),
                                    existing,
                                    detail.salesAttributes()));
            if (!Long.toString(total).equals(detail.totalStock()))
                throw invalid("Total inventory metadata requires migration");
        } catch (ResponseStatusException failure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Product is not publishable");
        } catch (IllegalArgumentException | NullPointerException | ClassCastException failure) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Stored publication metadata is invalid");
        }
    }

    private List<String> allocate(Input input) {
        var result = new ArrayList<String>();
        for (var sku : input.skus())
            result.add(sku.skuId() == null ? ids.next("sku") : sku.skuId());
        return result;
    }

    private Resolved resolve(String shopId, Input input, boolean requireEnabled) {
        category("0", input.platformCategoryId(), requireEnabled);
        category(shopId, input.shopCategoryId(), requireEnabled);
        if (input.brandId() != null
                && db.queryForObject(
                                "SELECT COUNT(*) FROM product_brand b JOIN product_brand_category c"
                                    + " ON b.brand_id=c.brand_id WHERE b.brand_id=? AND (b.status=1"
                                    + " OR ?=FALSE) AND c.shop_id=0 AND c.category_id=?",
                                Integer.class,
                                input.brandId(),
                                requireEnabled,
                                input.platformCategoryId())
                        != 1)
            throw invalid("Brand must be enabled and associated with selected platform category");
        var available =
                db.queryForList(
                        "SELECT a.* FROM product_platform_attr a JOIN"
                                + " product_platform_attr_category c ON a.attr_id=c.attr_id WHERE"
                                + " c.category_id=? AND c.shop_id=0",
                        input.platformCategoryId());
        var attrs = new HashMap<String, Map<String, Object>>();
        for (var a : available) attrs.put(a.get("attr_id").toString(), a);
        var basic = new ArrayList<BasicSnapshot>();
        var seen = new HashSet<String>();
        var refs = new ArrayList<Reference>();
        for (var value : input.basicAttributes()) {
            if (!seen.add(value.attrId())) throw invalid("Duplicate basic attribute");
            var attr = attrs.get(value.attrId());
            if (attr == null || ((Number) attr.get("attr_type")).intValue() != 1)
                throw invalid("Basic attribute not associated with selected platform category");
            basic.add(
                    new BasicSnapshot(value.attrId(), attr.get("name").toString(), value.value()));
            refs.add(new Reference(value.attrId(), "PLATFORM"));
        }
        for (var a : available)
            if (((Number) a.get("attr_type")).intValue() == 1
                    && flag(a.get("required_flag"))
                    && !seen.contains(a.get("attr_id").toString()))
                throw invalid("Important basic attribute required");
        var axes = new ArrayList<AxisSnapshot>();
        var axisIds = new HashSet<String>();
        var names = new HashSet<String>();
        for (var axis : input.salesAttributes()) {
            if (!axisIds.add(axis.attrId())) throw invalid("Duplicate sales axis");
            var merchant =
                    db.queryForList(
                            "SELECT * FROM product_shop_attr WHERE shop_id=? AND attr_id=?",
                            shopId,
                            axis.attrId());
            var platform = attrs.get(axis.attrId());
            boolean validPlatform =
                    platform != null && ((Number) platform.get("attr_type")).intValue() == 0;
            if (merchant.isEmpty() && !validPlatform) throw invalid("Sales attribute unavailable");
            if (!merchant.isEmpty() && validPlatform)
                throw invalid("Ambiguous sales attribute source");
            var attr = merchant.isEmpty() ? platform : merchant.get(0);
            String source = merchant.isEmpty() ? "PLATFORM" : "MERCHANT";
            String name = attr.get("name").toString();
            if (!names.add(name)) throw invalid("Sales axis names must differ");
            List<String> allowed =
                    decode(attr.get("values_json"), new TypeReference<>() {}, List.of());
            for (var value : axis.values())
                if (!allowed.contains(value.value()))
                    throw invalid("Sales value not in attribute catalog");
            axes.add(new AxisSnapshot(axis.attrId(), source, name, List.copyOf(axis.values())));
            refs.add(new Reference(axis.attrId(), source));
        }
        return new Resolved(basic, axes, refs);
    }

    private List<StoredSku> skus(
            Input input,
            Resolved resolved,
            List<String> allocated,
            Map<String, Sku> existing,
            List<AxisSnapshot> previousAxes) {
        var oldCombinations = new HashMap<Map<AxisIdentity, String>, String>();
        for (var previous : existing.values())
            oldCombinations.put(identity(previous.specs(), previousAxes), previous.skuId());
        var result = new ArrayList<StoredSku>();
        var seenIds = new HashSet<String>();
        var combinations = new HashSet<List<String>>();
        for (int index = 0; index < input.skus().size(); index++) {
            var sku = input.skus().get(index);
            String skuId = allocated.get(index);
            if (sku.skuId() == null && existing.containsKey(skuId))
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "Allocated SKU ID already exists");
            if (!seenIds.add(skuId)) throw invalid("Duplicate SKU ID");
            if (sku.skuId() != null) {
                Sku previous = existing.get(sku.skuId());
                if (previous == null)
                    throw new ResponseStatusException(
                            HttpStatus.NOT_FOUND, "SKU does not belong to this product");
                if (!identity(previous.specs(), previousAxes)
                        .equals(identity(sku.specs(), resolved.axes())))
                    throw invalid(
                            "Existing SKU specifications cannot change; create a new combination");
                if (sku.stock() < previous.stock())
                    throw invalid("Existing SKU inventory cannot decrease");
            }
            String previousId = oldCombinations.get(identity(sku.specs(), resolved.axes()));
            if (previousId != null && !previousId.equals(sku.skuId()))
                throw invalid("Existing specification combination must retain its SKU ID");
            if (sku.specs().size() != resolved.axes().size())
                throw invalid("SKU must specify exactly the selected axes");
            var combination = new ArrayList<String>();
            var named = new LinkedHashMap<String, String>();
            for (var axis : resolved.axes()) {
                String value = sku.specs().get(axis.attrId());
                if (value == null || axis.values().stream().noneMatch(v -> v.value().equals(value)))
                    throw invalid("SKU references an unselected sales value");
                combination.add(value);
                named.put(axis.name(), value);
            }
            if (!combinations.add(List.copyOf(combination)))
                throw invalid("Duplicate SKU combination");
            long fen = money(sku.price(), false);
            Long market = sku.marketPrice() == null ? null : money(sku.marketPrice(), true);
            result.add(
                    new StoredSku(
                            skuId, named, BigDecimal.valueOf(fen, 2), fen, market, sku.stock()));
        }
        return result;
    }

    private Map<AxisIdentity, String> identity(Map<String, String> specs, List<AxisSnapshot> axes) {
        var key = new HashMap<AxisIdentity, String>();
        for (var axis : axes)
            key.put(new AxisIdentity(axis.attrId(), axis.source()), specs.get(axis.attrId()));
        return Collections.unmodifiableMap(key);
    }

    private ResponseStatusException migrationRequired() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT, "SKU specifications require migration");
    }

    private void writeSkus(String spu, List<StoredSku> skus) {
        for (var s : skus)
            db.update(
                    "INSERT INTO"
                        + " product_sku(sku_id,spu_id,specs,price,price_fen,market_price_fen,available_stock)"
                        + " VALUES(?,?,?,?,?,?,?)",
                    s.id(),
                    spu,
                    encode(s.namedSpecs()),
                    s.price(),
                    s.fen(),
                    s.marketFen(),
                    s.stock());
    }

    private void references(String spu, Resolved resolved) {
        db.update("DELETE FROM product_spu_attr_reference WHERE spu_id=?", spu);
        for (var r : new LinkedHashSet<>(resolved.refs()))
            db.update(
                    "INSERT INTO product_spu_attr_reference(spu_id,attr_id,attr_source)"
                            + " VALUES(?,?,?)",
                    spu,
                    r.id(),
                    r.source());
    }

    private void category(String shop, String categoryId, boolean requireEnabled) {
        String current = categoryId;
        var seen = new HashSet<String>();
        while (current != null) {
            if (!seen.add(current)) throw invalid("Invalid category hierarchy");
            var rows =
                    db.queryForList(
                            "SELECT parent_id,status FROM product_category WHERE shop_id=? AND"
                                    + " category_id=?",
                            shop,
                            current);
            if (rows.isEmpty()) throw invalid("Category not in selected domain");
            var row = rows.get(0);
            if (requireEnabled && ((Number) row.get("status")).intValue() != 1)
                throw invalid("Category or ancestor disabled");
            current = string(row.get("parent_id"));
        }
    }

    private static void validate(Input v, boolean update) {
        if (v == null) throw invalid("Product input required");
        nonblank(v.name());
        nonblank(v.sellingPoints());
        nonblank(v.mainImage());
        id(v.platformCategoryId());
        id(v.shopCategoryId());
        if (v.brandId() != null) id(v.brandId());
        if (v.sortOrder() != null && (v.sortOrder() < 0 || v.sortOrder() > 32767))
            throw invalid("Sort outside range");
        if (v.carouselImages() == null
                || v.carouselImages().isEmpty()
                || v.carouselImages().size() > 9)
            throw invalid("One to nine carousel images required");
        v.carouselImages().forEach(ProductPublication::nonblank);
        if (v.basicAttributes() == null
                || v.salesAttributes() == null
                || v.salesAttributes().size() > 2
                || v.skus() == null
                || v.skus().isEmpty()) throw invalid("Attribute and SKU arrays required");
        for (var b : v.basicAttributes()) {
            if (b == null) throw invalid("Basic attribute required");
            id(b.attrId());
            nonblank(b.value());
        }
        for (int i = 0; i < v.salesAttributes().size(); i++) {
            var a = v.salesAttributes().get(i);
            if (a == null) throw invalid("Sales axis required");
            id(a.attrId());
            if (a.values() == null || a.values().isEmpty()) throw invalid("Axis values required");
            var seen = new HashSet<String>();
            for (var x : a.values()) {
                if (x == null) throw invalid("Sales value required");
                nonblank(x.value());
                if (!seen.add(x.value())) throw invalid("Duplicate selected value");
                if (x.image() != null) {
                    nonblank(x.image());
                    if (i != 0) throw invalid("Only first sales axis supports images");
                }
            }
        }
        if (v.salesAttributes().isEmpty() && v.skus().size() != 1)
            throw invalid("No sales axes requires exactly one SKU");
        for (var s : v.skus()) {
            if (s == null || s.specs() == null || s.stock() < 0)
                throw invalid("Valid SKU required");
            if (s.skuId() != null) {
                if (!update) throw invalid("New SKU ID is server managed");
                id(s.skuId());
            }
            for (var e : s.specs().entrySet()) {
                id(e.getKey());
                nonblank(e.getValue());
            }
            money(s.price(), false);
            if (s.marketPrice() != null) money(s.marketPrice(), true);
        }
    }

    private static long money(BigDecimal value, boolean zero) {
        try {
            if (value == null || value.signum() < 0 || (!zero && value.signum() == 0))
                throw invalid("Positive SKU price required");
            return value.movePointRight(2).longValueExact();
        } catch (ArithmeticException e) {
            throw invalid("Price must be exact cents within signed long range");
        }
    }

    private static long total(List<StoredSku> skus) {
        long total = 0;
        try {
            for (var sku : skus) total = Math.addExact(total, sku.stock());
            return total;
        } catch (ArithmeticException e) {
            throw invalid("Total inventory overflow");
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Product serialization failed");
        }
    }

    private <T> T decode(Object value, TypeReference<T> type, T fallback) {
        if (value == null) return fallback;
        try {
            return json.readValue(value.toString(), type);
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Product data unavailable");
        }
    }

    private static boolean flag(Object value) {
        return Boolean.TRUE.equals(value) || (value instanceof Number n && n.intValue() == 1);
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static void nonblank(String value) {
        if (value == null || value.isBlank()) throw invalid("Nonblank text required");
    }

    private static String id(String value) {
        try {
            return ProductActor.id(value);
        } catch (IllegalArgumentException e) {
            throw invalid("Canonical positive ID required");
        }
    }

    public static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
