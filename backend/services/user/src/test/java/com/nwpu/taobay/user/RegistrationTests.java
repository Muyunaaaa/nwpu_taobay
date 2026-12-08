package com.nwpu.taobay.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RegistrationTests {
    private static final String TOKEN = "registration-test-service-token-32-chars";
    private static final String PHONE = "13800000081";
    private static final AtomicInteger consumes = new AtomicInteger();
    private static final AtomicInteger allocations = new AtomicInteger();
    private static volatile int authStatus = 204;
    private static volatile String leafValue = "9007199254740993";
    private static final HttpServer dependencies = startDependencies();
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    private static HttpServer startDependencies() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/internal/registration-codes/consume", exchange -> {
                consumes.incrementAndGet();
                var request = new ObjectMapper().readTree(exchange.getRequestBody());
                boolean valid = TOKEN.equals(exchange.getRequestHeaders().getFirst("X-Registration-Service-Token"))
                        && PHONE.equals(request.path("phone").asText())
                        && "REGISTER".equals(request.path("purpose").asText())
                        && "123456".equals(request.path("code").asText());
                exchange.sendResponseHeaders(valid ? authStatus : 400, -1);
                exchange.close();
            });
            server.createContext("/api/segment/get/member", exchange -> {
                allocations.incrementAndGet();
                byte[] body = leafValue.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        String url = "http://127.0.0.1:" + dependencies.getAddress().getPort();
        properties.add("registration.auth-url", () -> url);
        properties.add("registration.leaf-url", () -> url);
        properties.add("registration.leaf-key", () -> "member");
        properties.add("registration.service-token", () -> TOKEN);
    }

    @BeforeEach
    void prepare() {
        consumes.set(0);
        allocations.set(0);
        authStatus = 204;
        leafValue = "9007199254740993";
        removeAccount();
    }

    @AfterEach
    void removeAccount() { jdbc.update("DELETE FROM member_account WHERE phone = ?", PHONE); }

    @AfterAll
    static void stop() { dependencies.stop(0); }

    @Test
    void registersUsingLeafIdAndServerChannelWithoutAutoLogin() {
        var result = register(body(), "Mozilla Android Mobile");
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getBody()).contains("\"memberId\":\"9007199254740993\"", "\"nextAction\":\"LOGIN\"")
                .doesNotContain("token", "Member123", "123456");
        var row = jdbc.queryForMap("SELECT * FROM member_account WHERE phone = ?", PHONE);
        assertThat(row.get("registration_channel")).isEqualTo("MOBILE");
        assertThat(row.get("membership_level")).isEqualTo("ORDINARY");
        assertThat(((Number) row.get("points")).longValue()).isZero();
        assertThat(consumes.get()).isEqualTo(1);
        assertThat(allocations.get()).isEqualTo(1);
        assertThat(register(body(), "PC").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(consumes.get()).isEqualTo(1);
    }

    @Test
    void validatesBeforeConsumingCodeOrAllocatingId() {
        for (var invalid : Map.<String, Object>of("phone", "123", "password", "abcdef",
                "confirmPassword", "Different123", "code", "12", "agreementsAccepted", false).entrySet()) {
            var request = body();
            request.put(invalid.getKey(), invalid.getValue());
            assertThat(register(request, "PC").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(consumes.get()).isZero();
        assertThat(allocations.get()).isZero();
    }

    @Test
    void rejectsBadCodesBeforeLeafAndFailsClosedOnDependencies() {
        authStatus = 400;
        assertThat(register(body(), "PC").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(allocations.get()).isZero();
        authStatus = 503;
        assertThat(register(body(), "PC").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(allocations.get()).isZero();
        authStatus = 204;
        for (String badId : new String[]{"-1", "0", "unavailable", ""}) {
            leafValue = badId;
            assertThat(register(body(), "PC").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_account WHERE phone = ?", Integer.class, PHONE)).isZero();
    }

    private ResponseEntity<String> register(Map<String, Object> body, String agent) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("User-Agent", agent);
        return http.exchange("/mall4cloud_user/ua/user/register", HttpMethod.POST,
                new HttpEntity<>(body, headers), String.class);
    }

    private static Map<String, Object> body() {
        return new java.util.HashMap<>(Map.of("phone", PHONE, "password", "Member123!",
                "confirmPassword", "Member123!", "code", "123456", "agreementsAccepted", true));
    }
}
