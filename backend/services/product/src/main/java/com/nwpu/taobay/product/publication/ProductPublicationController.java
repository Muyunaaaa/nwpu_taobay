package com.nwpu.taobay.product.publication;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.nwpu.taobay.product.common.ProductAccess;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@RestController
@Profile("product-db")
class ProductPublicationController {
    private static final String BASE = "/mall4cloud_product/admin/spu";
    private final ProductPublication publication;
    private final ProductAccess access;
    private final ObjectReader reader;

    ProductPublicationController(
            ProductPublication publication, ProductAccess access, ObjectMapper json) {
        this.publication = publication;
        this.access = access;
        // Read decimals without passing through IEEE-754 and reject duplicate object keys.
        this.reader =
                json.readerFor(JsonNode.class)
                        .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature());
    }

    @PostMapping(BASE)
    Object create(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody String raw,
            @RequestParam MultiValueMap<String, String> query) {
        var actor = access.require(auth, "product:spu:create", "POST", BASE);
        query(query, Set.of());
        return Map.of("spuId", publication.create(actor, input(parse(raw), false)));
    }

    @GetMapping(BASE)
    Object get(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam MultiValueMap<String, String> query) {
        var actor = access.require(auth, "product:spu:read", "GET", BASE);
        query(query, Set.of("spuId"));
        return publication.get(actor, query.getFirst("spuId"));
    }

    @PutMapping(BASE)
    void update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody String raw,
            @RequestParam MultiValueMap<String, String> query) {
        var actor = access.require(auth, "product:spu:update", "PUT", BASE);
        query(query, Set.of());
        var body = parse(raw);
        var input = input(body, true);
        publication.update(actor, string(body, "spuId", false), input);
    }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}

    private JsonNode parse(String raw) {
        try {
            return reader.readValue(raw);
        } catch (JsonProcessingException e) {
            throw ProductPublication.invalid("Valid product JSON required");
        }
    }

    private static ProductPublication.Input input(JsonNode body, boolean update) {
        var allowed =
                new java.util.HashSet<>(
                        Set.of(
                                "name",
                                "sellingPoints",
                                "platformCategoryId",
                                "shopCategoryId",
                                "brandId",
                                "sortOrder",
                                "mainImage",
                                "carouselImages",
                                "description",
                                "basicAttributes",
                                "salesAttributes",
                                "skus"));
        if (update) allowed.add("spuId");
        fields(body, allowed);
        if (update) string(body, "spuId", false);
        var images = new ArrayList<String>();
        for (var image : array(body, "carouselImages")) {
            if (!image.isTextual()) throw ProductPublication.invalid("String image required");
            images.add(image.textValue());
        }
        var basic = new ArrayList<ProductPublication.Basic>();
        for (var value : array(body, "basicAttributes")) {
            fields(value, Set.of("attrId", "value"));
            basic.add(
                    new ProductPublication.Basic(
                            string(value, "attrId", false), string(value, "value", false)));
        }
        var sales = new ArrayList<ProductPublication.Axis>();
        for (var axis : array(body, "salesAttributes")) {
            fields(axis, Set.of("attrId", "values"));
            var values = new ArrayList<ProductPublication.Value>();
            for (var value : array(axis, "values")) {
                fields(value, Set.of("value", "image"));
                values.add(
                        new ProductPublication.Value(
                                string(value, "value", false), string(value, "image", true)));
            }
            sales.add(new ProductPublication.Axis(string(axis, "attrId", false), values));
        }
        var skus = new ArrayList<ProductPublication.SkuInput>();
        for (var sku : array(body, "skus")) {
            fields(
                    sku,
                    update
                            ? Set.of("skuId", "specs", "price", "marketPrice", "stock")
                            : Set.of("specs", "price", "marketPrice", "stock"));
            var specs = sku.path("specs");
            if (!specs.isObject())
                throw ProductPublication.invalid("SKU specifications object required");
            var mapped = new LinkedHashMap<String, String>();
            specs.fields()
                    .forEachRemaining(
                            e -> {
                                if (!e.getValue().isTextual())
                                    throw ProductPublication.invalid(
                                            "String specification value required");
                                mapped.put(e.getKey(), e.getValue().textValue());
                            });
            skus.add(
                    new ProductPublication.SkuInput(
                            update ? string(sku, "skuId", true) : null,
                            mapped,
                            money(sku, "price", false),
                            money(sku, "marketPrice", true),
                            integer(sku, "stock", false)));
        }
        return new ProductPublication.Input(
                string(body, "name", false),
                string(body, "sellingPoints", false),
                string(body, "platformCategoryId", false),
                string(body, "shopCategoryId", false),
                string(body, "brandId", true),
                integer(body, "sortOrder", true),
                string(body, "mainImage", false),
                images,
                string(body, "description", true),
                basic,
                sales,
                skus);
    }

    private static String string(JsonNode object, String key, boolean optional) {
        var node = object.get(key);
        if (optional && (node == null || node.isNull())) return null;
        if (node == null || !node.isTextual())
            throw ProductPublication.invalid("String " + key + " required");
        return node.textValue();
    }

    private static Integer integer(JsonNode object, String key, boolean optional) {
        var node = object.get(key);
        if (optional && (node == null || node.isNull())) return null;
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt())
            throw ProductPublication.invalid("Integer " + key + " required");
        return node.intValue();
    }

    private static BigDecimal money(JsonNode object, String key, boolean optional) {
        var node = object.get(key);
        if (optional && (node == null || node.isNull())) return null;
        if (node == null || !node.isNumber())
            throw ProductPublication.invalid("Numeric " + key + " required");
        return node.decimalValue();
    }

    private static JsonNode array(JsonNode object, String key) {
        var node = object.path(key);
        if (!node.isArray()) throw ProductPublication.invalid("Array " + key + " required");
        return node;
    }

    private static void fields(JsonNode body, Set<String> allowed) {
        if (body == null || !body.isObject())
            throw ProductPublication.invalid("Product object required");
        body.fieldNames()
                .forEachRemaining(
                        key -> {
                            if (!allowed.contains(key))
                                throw ProductPublication.invalid("Unknown product field");
                        });
    }

    private static void query(MultiValueMap<String, String> query, Set<String> allowed) {
        query.forEach(
                (key, values) -> {
                    if (!allowed.contains(key) || values.size() != 1)
                        throw ProductPublication.invalid("Unknown or repeated query");
                });
    }
}
