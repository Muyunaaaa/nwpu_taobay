package com.nwpu.taobay.product.stock;

import static com.nwpu.taobay.product.stock.SkuStockLocks.bad;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.nwpu.taobay.product.membersecurity.ProductMemberAccess;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Set;

@RestController
@Profile("product-db")
@RequestMapping("/mall4cloud_product/a/sku_stock_lock")
class SkuStockLockController {
    private final SkuStockLocks locks;
    private final ProductMemberAccess members;
    private final ObjectReader reader;
    private final String secret;

    SkuStockLockController(
            SkuStockLocks locks, ProductMemberAccess members, ObjectMapper mapper,
            @Value("${product.order-service-token:}") String secret) {
        this.locks = locks;
        this.members = members;
        this.secret = secret;
        this.reader = mapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature());
    }

    @ModelAttribute
    void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping
    Object read(HttpServletRequest request) {
        String member = members.require(request.getHeader("Authorization"));
        noBody(request);
        var params = request.getParameterMap();
        if (params.containsKey("orderNo")) return locks.get(member, orderQuery(request));
        if (!Set.of("page", "size").containsAll(params.keySet())) throw bad("Unexpected parameter");
        return locks.list(member, number(request, "page", 1), number(request, "size", 20));
    }

    @PostMapping
    SkuStockLocks.Reservation reserve(HttpServletRequest request) {
        requireOrderService(request);
        var body = body(request);
        fields(body, Set.of("orderNo", "memberId", "items"));
        if (!body.path("items").isArray()) throw bad("Item array required");
        var items = new ArrayList<SkuStockLocks.Item>();
        for (JsonNode item : body.path("items")) {
            fields(item, Set.of("spuId", "skuId", "quantity"));
            var quantity = item.path("quantity");
            if (!quantity.isIntegralNumber() || !quantity.canConvertToInt())
                throw bad("Integer quantity required");
            items.add(new SkuStockLocks.Item(
                    text(item, "spuId"), text(item, "skuId"), quantity.intValue()));
        }
        return locks.reserve(text(body, "orderNo"), text(body, "memberId"), items);
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirm(HttpServletRequest request) {
        requireOrderService(request);
        var body = body(request);
        fields(body, Set.of("orderNo", "status"));
        if (!"CONFIRMED".equals(text(body, "status"))) throw bad("Expected CONFIRMED");
        locks.confirm(text(body, "orderNo"));
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release(HttpServletRequest request) {
        requireOrderService(request);
        noBody(request);
        locks.release(orderQuery(request));
    }

    private void requireOrderService(HttpServletRequest request) {
        if (secret.isBlank() || secret.length() < 32)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        var values = request.getHeaders("X-Order-Service-Token");
        if (!values.hasMoreElements()
                || !MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8),
                        values.nextElement().getBytes(StandardCharsets.UTF_8))
                || values.hasMoreElements())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private JsonNode body(HttpServletRequest request) {
        if (request.getQueryString() != null) throw bad("Unexpected query");
        try {
            String type = request.getContentType();
            if (type == null || !MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(type)))
                throw bad("JSON content type required");
            var bytes = request.getInputStream().readNBytes(16385);
            if (bytes.length > 16384) throw bad("Body exceeds 16 KiB");
            return reader.readValue(bytes);
        } catch (IOException | IllegalArgumentException e) {
            throw bad("Invalid JSON request");
        }
    }

    private static String text(JsonNode json, String key) {
        if (!json.path(key).isTextual()) throw bad("String " + key + " required");
        return json.path(key).textValue();
    }

    private static void fields(JsonNode value, Set<String> allowed) {
        if (value == null || !value.isObject()) throw bad("Object required");
        value.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) throw bad("Unexpected field");
        });
    }

    private static void noBody(HttpServletRequest request) {
        try {
            if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null
                    || request.getInputStream().read() != -1) throw bad("Unexpected body");
        } catch (IOException e) {
            throw bad("Invalid request");
        }
    }

    private static String orderQuery(HttpServletRequest request) {
        var params = request.getParameterMap();
        if (params.size() != 1 || !params.containsKey("orderNo") || params.get("orderNo").length != 1)
            throw bad("Exactly one orderNo required");
        return request.getParameter("orderNo");
    }

    private static int number(HttpServletRequest request, String name, int defaultValue) {
        String[] values = request.getParameterValues(name);
        if (values == null) return defaultValue;
        if (values.length != 1 || !values[0].matches("[1-9][0-9]{0,8}"))
            throw bad("Invalid " + name);
        return Integer.parseInt(values[0]);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}
}
