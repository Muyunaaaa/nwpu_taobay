package com.nwpu.taobay.product.attribute;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductPlatformAccess;
import com.nwpu.taobay.product.common.ProductRealm;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Set;

@RestController
@Profile("product-db")
class ProductAttributeController {
    private static final String BASE = "/mall4cloud_product/admin/attr";
    private final ProductAttributes attributes;
    private final ProductAccess access;
    private final ProductPlatformAccess platformAccess;
    private final PlatformProductAttributes platformAttributes;

    ProductAttributeController(
            ProductAttributes attributes,
            ProductAccess access,
            ProductPlatformAccess platformAccess,
            PlatformProductAttributes platformAttributes) {
        this.attributes = attributes;
        this.access = access;
        this.platformAccess = platformAccess;
        this.platformAttributes = platformAttributes;
    }

    @GetMapping(BASE + "/page")
    Object page(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm)) {
            platformAccess.require(auth, "product:attr:page", "GET", BASE + "/page");
            query(query, Set.of("name", "page", "size"));
            return platformAttributes.page(
                    query.getFirst("name"),
                    number(query.getFirst("page"), 1),
                    number(query.getFirst("size"), 10));
        }
        var actor = access.require(auth, "product:attr:page", "GET", BASE + "/page");
        query(query, Set.of("name", "page", "size"));
        return attributes.page(
                actor,
                query.getFirst("name"),
                number(query.getFirst("page"), 1),
                number(query.getFirst("size"), 10));
    }

    @GetMapping(BASE + "/get_shop_attrs")
    Object shop(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm)) {
            platformAccess.require(auth, "product:attr:list", "GET", BASE + "/get_shop_attrs");
            query(query, Set.of("shopId"));
            return attributes.shopAttributesForPlatform(query.getFirst("shopId"));
        }
        var actor = access.require(auth, "product:attr:list", "GET", BASE + "/get_shop_attrs");
        query(query, Set.of());
        return attributes.shopAttributes(actor);
    }

    @GetMapping(BASE)
    Object get(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm)) {
            platformAccess.require(auth, "product:attr:read", "GET", BASE);
            query(query, Set.of("attrId"));
            return platformAttributes.get(query.getFirst("attrId"));
        }
        var actor = access.require(auth, "product:attr:read", "GET", BASE);
        query(query, Set.of("attrId"));
        return attributes.get(actor, query.getFirst("attrId"));
    }

    @PostMapping(BASE)
    Object create(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestBody JsonNode body,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm)) {
            var platformActor = platformAccess.require(auth, "product:attr:create", "POST", BASE);
            query(query, Set.of());
            return java.util.Map.of(
                    "attrId", platformAttributes.create(platformActor, platformInput(body, false)));
        }
        var actor = access.require(auth, "product:attr:create", "POST", BASE);
        query(query, Set.of());
        return java.util.Map.of("attrId", attributes.create(actor, input(body, false)));
    }

    @PutMapping(BASE)
    void update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestBody JsonNode body,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm)) {
            var platformActor = platformAccess.require(auth, "product:attr:update", "PUT", BASE);
            query(query, Set.of());
            var input = platformInput(body, true);
            platformAttributes.update(platformActor, body.path("attrId").textValue(), input);
            return;
        }
        var actor = access.require(auth, "product:attr:update", "PUT", BASE);
        query(query, Set.of());
        var input = input(body, true);
        attributes.update(actor, body.path("attrId").textValue(), input);
    }

    @DeleteMapping(BASE)
    void delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm)) {
            var platformActor = platformAccess.require(auth, "product:attr:delete", "DELETE", BASE);
            query(query, Set.of("attrId"));
            platformAttributes.delete(platformActor, query.getFirst("attrId"));
            return;
        }
        var actor = access.require(auth, "product:attr:delete", "DELETE", BASE);
        query(query, Set.of("attrId"));
        attributes.delete(actor, query.getFirst("attrId"));
    }

    @GetMapping(BASE + "/get_attrs_by_category_id")
    Object byCategory(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm))
            platformAccess.require(
                    auth, "product:attr:category-list", "GET", BASE + "/get_attrs_by_category_id");
        else
            access.require(
                    auth, "product:attr:category-list", "GET", BASE + "/get_attrs_by_category_id");
        query(query, Set.of("categoryId", "attrType"));
        String type = query.getFirst("attrType");
        if (type != null && !type.equals("0") && !type.equals("1"))
            throw ProductAttributes.invalid("Attribute type must be 0 or 1");
        return platformAttributes.byCategory(
                query.getFirst("categoryId"), type == null ? 1 : Integer.parseInt(type));
    }

    private static PlatformProductAttributes.Input platformInput(JsonNode body, boolean update) {
        if (body == null || !body.isObject())
            throw ProductAttributes.invalid("Attribute object required");
        var allowed =
                update
                        ? Set.of(
                                "attrId",
                                "name",
                                "description",
                                "values",
                                "attrType",
                                "searchType",
                                "required",
                                "categoryIds")
                        : Set.of(
                                "name",
                                "description",
                                "values",
                                "attrType",
                                "searchType",
                                "required",
                                "categoryIds");
        body.fieldNames()
                .forEachRemaining(
                        field -> {
                            if (!allowed.contains(field))
                                throw ProductAttributes.invalid("Unknown attribute field");
                        });
        if (!body.path("name").isTextual()
                || (body.has("description") && !body.path("description").isTextual())
                || (body.has("required") && !body.path("required").isBoolean())
                || (update && !body.path("attrId").isTextual()))
            throw ProductAttributes.invalid("Text attribute fields required");
        return new PlatformProductAttributes.Input(
                body.path("name").textValue(),
                body.has("description") ? body.path("description").textValue() : "",
                flag(body, "attrType", 1),
                flag(body, "searchType", 0),
                strings(body, "values"),
                strings(body, "categoryIds"),
                body.path("required").asBoolean(false));
    }

    private static int flag(JsonNode body, String key, int fallback) {
        if (!body.has(key)) return fallback;
        if (!body.path(key).isIntegralNumber() || !body.path(key).canConvertToInt())
            throw ProductAttributes.invalid("Integer attribute flag required");
        return body.path(key).intValue();
    }

    private static java.util.List<String> strings(JsonNode body, String key) {
        if (!body.has(key)) return java.util.List.of();
        if (!body.path(key).isArray()) throw ProductAttributes.invalid("Attribute array required");
        var values = new ArrayList<String>();
        for (var value : body.path(key)) {
            if (!value.isTextual())
                throw ProductAttributes.invalid("String attribute array required");
            values.add(value.textValue());
        }
        return values;
    }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}

    private static ProductAttributes.Input input(JsonNode body, boolean update) {
        if (body == null || !body.isObject())
            throw ProductAttributes.invalid("Attribute object required");
        var allowed =
                update
                        ? Set.of("attrId", "name", "description", "values")
                        : Set.of("name", "description", "values");
        body.fieldNames()
                .forEachRemaining(
                        field -> {
                            if (!allowed.contains(field))
                                throw ProductAttributes.invalid("Unknown attribute field");
                        });
        if (!body.path("name").isTextual()
                || (body.has("description") && !body.path("description").isTextual())) {
            throw ProductAttributes.invalid("Text attribute fields required");
        }
        if (update && !body.path("attrId").isTextual())
            throw ProductAttributes.invalid("String attribute ID required");
        if (!body.path("values").isArray())
            throw ProductAttributes.invalid("Attribute values array required");
        var values = new ArrayList<String>();
        for (var value : body.path("values")) {
            if (!value.isTextual())
                throw ProductAttributes.invalid("String attribute values required");
            values.add(value.textValue());
        }
        return new ProductAttributes.Input(
                body.path("name").textValue(),
                body.has("description") ? body.path("description").textValue() : "",
                values);
    }

    private static void query(MultiValueMap<String, String> query, Set<String> allowed) {
        query.forEach(
                (key, values) -> {
                    if (!allowed.contains(key) || values.size() != 1)
                        throw ProductAttributes.invalid("Unknown or repeated query parameter");
                });
    }

    private static int number(String value, int fallback) {
        if (value == null) return fallback;
        if (!value.matches("[1-9][0-9]*"))
            throw ProductAttributes.invalid("Positive pagination required");
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException failure) {
            throw ProductAttributes.invalid("Valid pagination required");
        }
    }
}
