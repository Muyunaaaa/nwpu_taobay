package com.nwpu.taobay.product.category;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.common.ProductAccess;

import org.springframework.context.annotation.Profile;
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
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("product-db")
public class ProductCategoryController {
    private static final String BASE = "/mall4cloud_product/admin/category";
    private final ProductCategories categories;
    private final ProductAccess access;

    public ProductCategoryController(ProductCategories categories, ProductAccess access) {
        this.categories = categories;
        this.access = access;
    }

    @GetMapping(BASE + "/shop_categories")
    Object shop(@RequestHeader(value = "Authorization", required = false) String auth) {
        return categories.shopCategories(
                access.require(auth, "product:category:list", "GET", BASE + "/shop_categories"));
    }

    @GetMapping(BASE + "/platform_categories")
    Object platform(@RequestHeader(value = "Authorization", required = false) String auth) {
        access.require(
                auth, "product:category:platform-list", "GET", BASE + "/platform_categories");
        return categories.platformCategories();
    }

    @GetMapping(BASE + "/get_list_by_parent_id")
    Object children(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(defaultValue = "0") String parentId,
            @RequestParam(defaultValue = "SHOP") String scope,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        var actor =
                access.require(
                        auth, "product:category:children", "GET", BASE + "/get_list_by_parent_id");
        if (!scope.equals("SHOP") && !scope.equals("PLATFORM"))
            throw new ResponseStatusException(BAD_REQUEST);
        return categories.children(actor, parentId, scope.equals("PLATFORM"), page, size);
    }

    @GetMapping(BASE)
    Object find(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam String categoryId) {
        return categories.find(
                access.require(auth, "product:category:read", "GET", BASE), categoryId);
    }

    @PostMapping(BASE)
    Object create(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        var actor = access.require(auth, "product:category:create", "POST", BASE);
        reject(body, "categoryId");
        return categories.create(actor, input(body));
    }

    @PutMapping(BASE)
    Object update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        var actor = access.require(auth, "product:category:update", "PUT", BASE);
        return categories.update(actor, text(body, "categoryId", null), input(body));
    }

    @DeleteMapping(BASE)
    void delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam String categoryId) {
        categories.delete(
                access.require(auth, "product:category:delete", "DELETE", BASE), categoryId);
    }

    @PutMapping(BASE + "/category_enable_or_disable")
    Object status(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        var actor =
                access.require(
                        auth,
                        "product:category:status",
                        "PUT",
                        BASE + "/category_enable_or_disable");
        reject(body, "shopId");
        reject(body, "scope");
        return categories.status(
                actor, text(body, "categoryId", null), integer(body, "status", null));
    }

    private static ProductCategories.CategoryInput input(JsonNode body) {
        for (String field :
                new String[] {"shopId", "scope", "level", "path", "status", "effectiveStatus"})
            reject(body, field);
        return new ProductCategories.CategoryInput(
                text(body, "parentId", "0"),
                text(body, "name", null),
                text(body, "image", null),
                text(body, "icon", ""),
                integer(body, "sortOrder", 1));
    }

    private static void reject(JsonNode body, String field) {
        if (body.has(field))
            throw new ResponseStatusException(BAD_REQUEST, "Server-managed field: " + field);
    }

    private static String text(JsonNode body, String field, String fallback) {
        if (!body.has(field) && fallback != null) return fallback;
        if (!body.path(field).isTextual())
            throw new ResponseStatusException(BAD_REQUEST, "Text required: " + field);
        return body.path(field).textValue();
    }

    private static int integer(JsonNode body, String field, Integer fallback) {
        if (!body.has(field) && fallback != null) return fallback;
        if (!body.path(field).isIntegralNumber() || !body.path(field).canConvertToInt())
            throw new ResponseStatusException(BAD_REQUEST);
        return body.path(field).intValue();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(BAD_REQUEST)
    void invalid() {}

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    @ResponseStatus(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
    void databaseUnavailable() {}
}
