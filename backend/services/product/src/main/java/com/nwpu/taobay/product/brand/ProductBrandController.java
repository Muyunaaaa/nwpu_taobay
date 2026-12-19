package com.nwpu.taobay.product.brand;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.common.ProductPlatformAccess;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

@RestController
@Profile("product-db")
class ProductBrandController {
    private static final String BASE = "/mall4cloud_product/platform/brand";
    private final ProductBrands brands;
    private final ProductPlatformAccess access;

    ProductBrandController(ProductBrands brands, ProductPlatformAccess access) {
        this.brands = brands;
        this.access = access;
    }

    @GetMapping(BASE)
    Object get(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam MultiValueMap<String, String> query) {
        access.require(auth, "product:brand:read", "GET", BASE);
        query(query, Set.of("brandId"));
        return brands.get(query.getFirst("brandId"));
    }

    @GetMapping(BASE + "/page")
    Object page(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam MultiValueMap<String, String> query) {
        access.require(auth, "product:brand:page", "GET", BASE + "/page");
        query(query, Set.of("page", "size"));
        return brands.page(number(query.getFirst("page"), 1), number(query.getFirst("size"), 10));
    }

    @PostMapping(BASE)
    Object create(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body,
            @RequestParam MultiValueMap<String, String> query) {
        var actor = access.require(auth, "product:brand:create", "POST", BASE);
        query(query, Set.of());
        return Map.of("brandId", brands.create(actor, input(body, false)));
    }

    @PutMapping(BASE)
    void update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body,
            @RequestParam MultiValueMap<String, String> query) {
        var actor = access.require(auth, "product:brand:update", "PUT", BASE);
        query(query, Set.of());
        var input = input(body, true);
        brands.update(actor, body.path("brandId").textValue(), input);
    }

    @DeleteMapping(BASE)
    void delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam MultiValueMap<String, String> query) {
        var actor = access.require(auth, "product:brand:delete", "DELETE", BASE);
        query(query, Set.of("brandId"));
        brands.delete(actor, query.getFirst("brandId"));
    }

    @PutMapping(BASE + "/update_brand_status")
    Object toggle(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody JsonNode body,
            @RequestParam MultiValueMap<String, String> query) {
        var actor =
                access.require(auth, "product:brand:status", "PUT", BASE + "/update_brand_status");
        query(query, Set.of());
        fields(body, Set.of("brandId"));
        if (!body.path("brandId").isTextual()) throw ProductBrands.invalid("Brand ID required");
        return brands.toggle(actor, body.path("brandId").textValue(), idempotencyKey);
    }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}

    private static ProductBrands.Input input(JsonNode body, boolean update) {
        fields(
                body,
                update
                        ? Set.of(
                                "brandId",
                                "name",
                                "description",
                                "logo",
                                "firstLetter",
                                "sortOrder",
                                "categoryIds")
                        : Set.of(
                                "name",
                                "description",
                                "logo",
                                "firstLetter",
                                "sortOrder",
                                "categoryIds"));
        for (String key : java.util.List.of("name", "logo", "firstLetter"))
            if (!body.path(key).isTextual())
                throw ProductBrands.invalid("String brand fields required");
        if (update && !body.path("brandId").isTextual())
            throw ProductBrands.invalid("Brand ID required");
        if (body.has("description") && !body.path("description").isTextual())
            throw ProductBrands.invalid("String description required");
        if (body.has("sortOrder")
                && (!body.path("sortOrder").isIntegralNumber()
                        || !body.path("sortOrder").canConvertToInt()))
            throw ProductBrands.invalid("Integer sort required");
        var categories = new ArrayList<String>();
        if (body.has("categoryIds")) {
            if (!body.path("categoryIds").isArray())
                throw ProductBrands.invalid("Category array required");
            for (var id : body.path("categoryIds")) {
                if (!id.isTextual()) throw ProductBrands.invalid("String category ID required");
                categories.add(id.textValue());
            }
        }
        return new ProductBrands.Input(
                body.path("name").textValue(),
                body.has("description") ? body.path("description").textValue() : "",
                body.path("logo").textValue(),
                body.path("firstLetter").textValue(),
                body.has("sortOrder") ? body.path("sortOrder").intValue() : 0,
                categories);
    }

    private static void fields(JsonNode body, Set<String> allowed) {
        if (body == null || !body.isObject()) throw ProductBrands.invalid("Brand object required");
        body.fieldNames()
                .forEachRemaining(
                        key -> {
                            if (!allowed.contains(key))
                                throw ProductBrands.invalid("Unknown brand field");
                        });
    }

    private static void query(MultiValueMap<String, String> query, Set<String> allowed) {
        query.forEach(
                (key, values) -> {
                    if (!allowed.contains(key) || values.size() != 1)
                        throw ProductBrands.invalid("Unknown or repeated query");
                });
    }

    private static int number(String value, int fallback) {
        if (value == null) return fallback;
        if (!value.matches("[1-9][0-9]*"))
            throw ProductBrands.invalid("Positive pagination required");
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException failure) {
            throw ProductBrands.invalid("Valid pagination required");
        }
    }
}
