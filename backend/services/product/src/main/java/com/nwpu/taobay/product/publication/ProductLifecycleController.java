package com.nwpu.taobay.product.publication;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.nwpu.taobay.product.common.*;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Set;

@RestController
@Profile("product-db")
class ProductLifecycleController {
    private static final String STATUS = "/mall4cloud_product/m/spu/prod_status";
    private static final String APPLY = "/mall4cloud_product/m/spu/relisting_application";
    private static final String REVIEW = "/mall4cloud_product/platform/spu/relisting_review";
    private final ProductLifecycle lifecycle;
    private final ProductAccess access;
    private final ProductPlatformAccess platformAccess;
    private final ObjectReader reader;

    ProductLifecycleController(
            ProductLifecycle lifecycle,
            ProductAccess access,
            ProductPlatformAccess platformAccess,
            ObjectMapper json) {
        this.lifecycle = lifecycle;
        this.access = access;
        this.platformAccess = platformAccess;
        this.reader =
                json.readerFor(JsonNode.class)
                        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature());
    }

    @ModelAttribute
    void noCache(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping(STATUS)
    Object get(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            HttpServletRequest request) {
        if (ProductRealm.platform(realm)) {
            var actor = platformAccess.require(auth, "product:spu:status:read", "GET", STATUS);
            return lifecycle.getPlatform(actor, query(request));
        }
        var actor = access.require(auth, "product:spu:status:read", "GET", STATUS);
        return lifecycle.get(actor, query(request));
    }

    @PutMapping(STATUS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void status(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            HttpServletRequest request) {
        if (ProductRealm.platform(realm)) {
            var actor = platformAccess.require(auth, "product:spu:status", "PUT", STATUS);
            var body = body(request, Set.of("spuId", "status", "reason"));
            lifecycle.statusPlatform(
                    actor, id(body, "spuId"), string(body, "status"), optional(body, "reason"));
        } else {
            var actor = access.require(auth, "product:spu:status", "PUT", STATUS);
            var body = body(request, Set.of("spuId", "status", "reason"));
            lifecycle.status(
                    actor, id(body, "spuId"), string(body, "status"), optional(body, "reason"));
        }
    }

    @PostMapping(APPLY)
    Object apply(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            HttpServletRequest request) {
        if (ProductRealm.platform(realm))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var actor = access.require(auth, "product:spu:relisting:apply", "POST", APPLY);
        var body = body(request, Set.of("spuId", "contentRevision", "applicationText"));
        return lifecycle.apply(
                actor,
                id(body, "spuId"),
                id(body, "contentRevision"),
                string(body, "applicationText"));
    }

    @PutMapping(REVIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void review(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            HttpServletRequest request) {
        if (!ProductRealm.platform(realm))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var actor = platformAccess.require(auth, "product:spu:relisting:review", "PUT", REVIEW);
        var body = body(request, Set.of("spuId", "applicationNo", "decision", "note"));
        lifecycle.review(
                actor,
                id(body, "spuId"),
                id(body, "applicationNo"),
                string(body, "decision"),
                optional(body, "note"));
    }

    private JsonNode body(HttpServletRequest request, Set<String> fields) {
        if (request.getQueryString() != null)
            throw ProductLifecycle.invalid("Query parameters are not supported");
        try {
            if (request.getContentType() == null)
                throw ProductLifecycle.invalid("JSON content type required");
            var type = MediaType.parseMediaType(request.getContentType());
            if (!"application".equalsIgnoreCase(type.getType())
                    || !"json".equalsIgnoreCase(type.getSubtype()))
                throw ProductLifecycle.invalid("JSON content type required");
        } catch (IllegalArgumentException failure) {
            throw ProductLifecycle.invalid("JSON content type required");
        }
        try {
            byte[] raw = request.getInputStream().readNBytes(16385);
            if (raw.length == 0 || raw.length > 16384)
                throw ProductLifecycle.invalid("JSON body within 16 KiB required");
            JsonNode body = reader.readValue(raw);
            if (body == null || !body.isObject())
                throw ProductLifecycle.invalid("JSON object required");
            body.fieldNames()
                    .forEachRemaining(
                            key -> {
                                if (!fields.contains(key))
                                    throw ProductLifecycle.invalid("Unknown field");
                            });
            return body;
        } catch (IOException failure) {
            throw ProductLifecycle.invalid("Valid JSON body required");
        }
    }

    private static String query(HttpServletRequest request) {
        try {
            if (request.getContentLengthLong() > 0
                    || request.getHeader("Transfer-Encoding") != null
                    || request.getInputStream().read() != -1)
                throw ProductLifecycle.invalid("Request body is not supported");
        } catch (IOException failure) {
            throw ProductLifecycle.invalid("Request body cannot be read");
        }
        var query = request.getParameterMap();
        if (request.getQueryString() == null
                || query.size() != 1
                || !query.containsKey("spuId")
                || query.get("spuId").length != 1)
            throw ProductLifecycle.invalid("Exactly one spuId query required");
        String value = query.get("spuId")[0];
        ProductLifecycle.id(value);
        return value;
    }

    private static String string(JsonNode body, String name) {
        var value = body.get(name);
        if (value == null || !value.isTextual())
            throw ProductLifecycle.invalid("String " + name + " required");
        return value.textValue();
    }

    private static String optional(JsonNode body, String name) {
        return body.has(name) ? string(body, name) : null;
    }

    private static String id(JsonNode body, String name) {
        String value = string(body, name);
        ProductLifecycle.id(value);
        return value;
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}
}
