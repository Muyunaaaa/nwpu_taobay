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
import org.springframework.transaction.TransactionException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@RestController
@Profile("product-db")
class ProductQuickEditController {
    private static final String PATH = "/mall4cloud_product/m/spu/update_spu_data";
    private final ProductQuickEdit quickEdit;
    private final ProductAccess access;
    private final ObjectReader reader;

    ProductQuickEditController(
            ProductQuickEdit quickEdit, ProductAccess access, ObjectMapper json) {
        this.quickEdit = quickEdit;
        this.access = access;
        this.reader =
                json.readerFor(JsonNode.class)
                        .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature());
    }

    @ModelAttribute
    void noCache(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @PutMapping(PATH)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody(required = false) String raw,
            @RequestParam MultiValueMap<String, String> query) {
        var actor = access.require(auth, "product:spu:update_data", "PUT", PATH);
        if (!query.isEmpty()) throw ProductQuickEdit.invalid("Query parameters are not supported");
        if (raw == null) throw ProductQuickEdit.invalid("Product JSON required");
        var body = parse(raw);
        fields(body, Set.of("spuId", "name", "sortOrder", "skus"));
        String spuId = string(body, "spuId");
        String name = body.has("name") ? string(body, "name") : null;
        Integer sort = body.has("sortOrder") ? integer(body, "sortOrder") : null;
        List<ProductQuickEdit.SkuChange> skus = null;
        if (body.has("skus")) {
            var array = body.get("skus");
            if (!array.isArray()) throw ProductQuickEdit.invalid("SKU changes array required");
            skus = new ArrayList<>();
            for (var sku : array) {
                fields(sku, Set.of("skuId", "price", "stock"));
                skus.add(
                        new ProductQuickEdit.SkuChange(
                                string(sku, "skuId"),
                                sku.has("price") ? money(sku, "price") : null,
                                sku.has("stock") ? integer(sku, "stock") : null));
            }
        }
        quickEdit.update(actor, spuId, new ProductQuickEdit.Input(name, sort, skus));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}

    private JsonNode parse(String raw) {
        try {
            return reader.readValue(raw);
        } catch (JsonProcessingException e) {
            throw ProductQuickEdit.invalid("Valid product JSON required");
        }
    }

    private static void fields(JsonNode body, Set<String> allowed) {
        if (body == null || !body.isObject()) throw ProductQuickEdit.invalid("Object required");
        body.fieldNames()
                .forEachRemaining(
                        key -> {
                            if (!allowed.contains(key))
                                throw ProductQuickEdit.invalid("Unknown product field");
                        });
    }

    private static String string(JsonNode body, String key) {
        var node = body.get(key);
        if (node == null || !node.isTextual())
            throw ProductQuickEdit.invalid("String " + key + " required");
        return node.textValue();
    }

    private static Integer integer(JsonNode body, String key) {
        var node = body.get(key);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt())
            throw ProductQuickEdit.invalid("Integer " + key + " required");
        return node.intValue();
    }

    private static BigDecimal money(JsonNode body, String key) {
        var node = body.get(key);
        if (node == null || !node.isNumber())
            throw ProductQuickEdit.invalid("Numeric " + key + " required");
        return node.decimalValue();
    }
}
