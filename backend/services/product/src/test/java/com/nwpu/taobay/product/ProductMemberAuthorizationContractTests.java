package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nwpu.taobay.product.membersecurity.ProductMemberAccess;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Tests the actual Feign request shape, response decoding and upstream status handling. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ProductMemberAuthorizationContractTests {
    private static final String HEADER = "Bearer " + "a".repeat(32) + "." + "b".repeat(64);
    private static final AtomicInteger STATUS = new AtomicInteger(200);
    private static final AtomicReference<String> BODY = new AtomicReference<>();
    private static final AtomicReference<String> AUTHORIZATION = new AtomicReference<>();
    private static final AtomicReference<String> METHOD = new AtomicReference<>();
    private static final AtomicReference<String> QUERY = new AtomicReference<>();
    private static final AtomicReference<String> REQUEST_BODY = new AtomicReference<>();
    private static final HttpServer SERVER = server();
    @Autowired ProductMemberAccess access;

    private static HttpServer server() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/mall4cloud_user/a/user/ma/user_detail_info",
                    exchange -> {
                        AUTHORIZATION.set(exchange.getRequestHeaders().getFirst("Authorization"));
                        METHOD.set(exchange.getRequestMethod());
                        QUERY.set(exchange.getRequestURI().getRawQuery());
                        REQUEST_BODY.set(
                                new String(
                                        exchange.getRequestBody().readAllBytes(),
                                        StandardCharsets.UTF_8));
                        byte[] body = BODY.get().getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(STATUS.get(), body.length);
                        exchange.getResponseBody().write(body);
                        exchange.close();
                    });
            server.start();
            return server;
        } catch (Exception failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("product.user-url", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Test
    void realClientUsesSelfProfileWithoutSelectorsAndRevalidatesEveryCall() {
        BODY.set(
                "{\"memberId\":\"9007199254740993\",\"phone\":\"13800000001\",\"membershipLevel\":\"NORMAL\",\"points\":\"0\",\"createdAt\":\"2026-01-01T00:00:00Z\"}");
        assertThat(access.require(HEADER)).isEqualTo("9007199254740993");
        assertThat(AUTHORIZATION.get()).isEqualTo(HEADER);
        assertThat(METHOD.get()).isEqualTo("GET");
        assertThat(QUERY.get()).isNull();
        assertThat(REQUEST_BODY.get()).isEmpty();
        // User maps expired sessions, non-member tokens and disabled/deleted accounts to 401.
        STATUS.set(401);
        BODY.set("{\"status\":401}");
        status(401);
        STATUS.set(503);
        BODY.set("{\"status\":503}");
        status(503);
        STATUS.set(200);
        BODY.set("{\"memberId\":17}");
        status(503);
        BODY.set("{\"memberId\":\"17\",\"shopId\":\"0\"}");
        status(503);
        BODY.set("not-json");
        status(503);
        BODY.set("{\"memberId\":\"17\"}");
        assertThat(access.require(HEADER)).isEqualTo("17");
    }

    private void status(int expected) {
        assertThatThrownBy(() -> access.require(HEADER))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(expected));
    }
}
