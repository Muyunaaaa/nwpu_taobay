package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductIds;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the actual Feign wire contract, with isolated HTTP fixtures for upstream services. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ProductAuthorizationContractTests {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicReference<String> BODY = new AtomicReference<>();
    private static final AtomicReference<String> SECRET = new AtomicReference<>();
    private static final AtomicReference<String> LEAF_PATH = new AtomicReference<>();
    private static final HttpServer SERVER = server();
    @Autowired ProductAccess access;
    @Autowired ProductIds ids;

    private static HttpServer server() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/internal/merchant-permissions/check",
                    exchange -> {
                        BODY.set(
                                new String(
                                        exchange.getRequestBody().readAllBytes(),
                                        StandardCharsets.UTF_8));
                        SECRET.set(exchange.getRequestHeaders().getFirst("X-Login-Service-Token"));
                        var request = JSON.readTree(BODY.get());
                        String token = request.path("token").asText();
                        int status = token.equals("member") ? 401 : 200;
                        String response =
                                "{\"allowed\":"
                                        + !token.equals("revoked")
                                        + ",\"identity\":{\"staffId\":\"11\",\"shopId\":\"22\",\"credentialVersion\":\"3\"}}";
                        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(status, bytes.length);
                        exchange.getResponseBody().write(bytes);
                        exchange.close();
                    });
            server.createContext(
                    "/api/segment/get/",
                    exchange -> {
                        LEAF_PATH.set(exchange.getRequestURI().getPath());
                        byte[] bytes = "9007199254740993".getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().set("Content-Type", "text/plain");
                        exchange.sendResponseHeaders(200, bytes.length);
                        exchange.getResponseBody().write(bytes);
                        exchange.close();
                    });
            server.start();
            return server;
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        registry.add("product.rbac-url", () -> url);
        registry.add("product.leaf-url", () -> url);
        registry.add("login.service-token", () -> "t".repeat(32));
    }

    @AfterAll
    static void close() {
        SERVER.stop(0);
    }

    @Test
    void actualClientsPreserveExactBindingRealmRejectionAndImmediateRevocation() throws Exception {
        String path = "/mall4cloud_product/admin/category";
        assertThat(
                        access.require("Bearer merchant", "product:category:create", "POST", path)
                                .shopId())
                .isEqualTo("22");
        assertThat(SECRET.get()).isEqualTo("t".repeat(32));
        var body = JSON.readTree(BODY.get());
        assertThat(body.path("token").asText()).isEqualTo("merchant");
        assertThat(body.path("permissionCode").asText()).isEqualTo("product:category:create");
        assertThat(body.path("httpMethod").asText()).isEqualTo("POST");
        assertThat(body.path("serverPath").asText()).isEqualTo(path);
        assertThatThrownBy(
                        () ->
                                access.require(
                                        "Bearer member", "product:category:create", "POST", path))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(401));
        assertThatThrownBy(
                        () ->
                                access.require(
                                        "Bearer revoked", "product:category:create", "POST", path))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(403));
        assertThat(ids.next("category")).isEqualTo("9007199254740993");
        assertThat(LEAF_PATH.get()).isEqualTo("/api/segment/get/product_category");
        assertThat(ids.next("attr")).isEqualTo("9007199254740993");
        assertThat(LEAF_PATH.get()).isEqualTo("/api/segment/get/product_attr");
        assertThat(ids.next("brand")).isEqualTo("9007199254740993");
        assertThat(LEAF_PATH.get()).isEqualTo("/api/segment/get/product_brand");
    }
}
