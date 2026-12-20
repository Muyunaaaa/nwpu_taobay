package com.nwpu.taobay.user;

import com.nwpu.taobay.user.account.MemberAccounts;
import com.nwpu.taobay.user.profile.MemberProfiles;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MemberAuthorizationTests {
    private static final String PROFILE = "/mall4cloud_user/a/user/ma/user_detail_info";
    private static final String SERVICE_TOKEN = "independent-member-session-service-token-32chars";
    private static final String FIRST = "a".repeat(32) + "." + "b".repeat(64);
    private static final String SECOND = "c".repeat(32) + "." + "d".repeat(64);
    private static final AtomicInteger calls = new AtomicInteger();
    private static volatile int authStatus = 200;
    private static volatile String authResponse;
    private static final HttpServer auth = startAuth();
    @Autowired TestRestTemplate http;
    @Autowired MemberAccounts accounts;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean MemberProfiles profiles;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("login.auth-url", () -> "http://127.0.0.1:" + auth.getAddress().getPort());
        properties.add("login.service-token", () -> SERVICE_TOKEN);
    }

    @BeforeEach
    void prepare() {
        clear();
        calls.set(0);
        authStatus = 200;
        authResponse = null;
        accounts.create(10071, "13800000071", "Member123!", "WEB");
        accounts.create(10072, "13800000072", "Member123!", "MOBILE");
    }

    @AfterEach
    void clear() { jdbc.update("DELETE FROM member_account WHERE id IN (10071, 10072)"); }

    @AfterAll
    static void stop() { auth.stop(0); }

    @Test
    void missingOrMalformedTokensCannotBeReplacedByIdentityHeaders() {
        assertThat(profile(null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(profile("invalid").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(calls.get()).isZero();
    }

    @Test
    void eachTokenReadsOnlyItsOwnCurrentProfileWithoutCredentialFields() {
        var first = profile(FIRST);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getHeaders().getCacheControl()).contains("no-store");
        assertThat(first.getBody()).contains("\"memberId\":\"10071\"", "13800000071", "ORDINARY", "createdAt")
                .doesNotContain("13800000072", "password", "$2a$", "Member123!");
        var second = profile(SECOND);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).contains("13800000072").doesNotContain("13800000071");
        jdbc.update("UPDATE member_account SET membership_level = 'VIP', points = 123 WHERE id = 10071");
        assertThat(profile(FIRST).getBody()).contains("VIP", "\"points\":\"123\"");
    }

    @Test
    void rejectsMemberSelectorsAndConsumerAccessToMerchantOrPlatformPaths() {
        assertThat(get(PROFILE + "?memberId=10072", FIRST).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(get(PROFILE + "?userId=10072", FIRST).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(get(PROFILE + "/10072", FIRST).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        for (String path : new String[]{"/mall4cloud_user/m/user/page", "/mall4cloud_user/p/user/page",
                "/mall4cloud_user/unlisted"}) {
            assertThat(get(path, FIRST).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void rejectsInactiveRevokedDisabledAndDeletedMembersWithoutCaching() {
        assertThat(profile(FIRST).getStatusCode()).isEqualTo(HttpStatus.OK);
        authResponse = "{\"active\":false,\"memberId\":null}";
        assertThat(profile(FIRST).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        authResponse = null;
        jdbc.update("UPDATE member_account SET status = 'DISABLED' WHERE id = 10071");
        assertThat(profile(FIRST).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        jdbc.update("DELETE FROM member_account WHERE id = 10071");
        assertThat(profile(FIRST).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(calls.get()).isEqualTo(4);
    }

    @Test
    void dependencyErrorsAndMalformedSessionResponsesFailClosed() {
        authStatus = 503;
        assertThat(profile(FIRST).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        authStatus = 403;
        assertThat(profile(FIRST).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        authStatus = 200;
        for (String malformed : new String[]{"{}", "{\"active\":true,\"memberId\":null}",
                "{\"active\":2,\"memberId\":\"10071\"}",
                "{\"active\":\"true\",\"memberId\":\"10071\"}",
                "{\"active\":true,\"memberId\":10071}",
                "{\"active\":true,\"memberId\":\"-1\"}", "{\"active\":true,\"memberId\":\"overflow123\"}"}) {
            authResponse = malformed;
            assertThat(profile(FIRST).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }
        authResponse = null;
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("test outage"))
                .when(profiles).findActive(10071L);
        assertThat(profile(FIRST).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void preservesPublicRegistrationHealthAndCredentialEndpointGuards() {
        assertThat(http.getForEntity("/actuator/health", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.postForEntity("/mall4cloud_user/ua/user/register", Map.of(), String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.postForEntity("/internal/member-credentials/verify",
                Map.of("phone", "13800000071", "password", "Member123!"), String.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get("/mall4cloud_user/area/list", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get("/mall4cloud_user/area/list_by_pid?pid=0", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.postForEntity("/mall4cloud_user/area/list", Map.of(), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get("/mall4cloud_user/user_addr/list", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(calls.get()).isZero();
    }

    private ResponseEntity<String> profile(String token) { return get(PROFILE, token); }

    private ResponseEntity<String> get(String path, String token) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        headers.set("X-Member-Id", "10072");
        headers.set("X-User-Id", "10072");
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private static HttpServer startAuth() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/internal/member-sessions/introspect", exchange -> {
                calls.incrementAndGet();
                var request = new com.fasterxml.jackson.databind.ObjectMapper().readTree(exchange.getRequestBody());
                int status = SERVICE_TOKEN.equals(exchange.getRequestHeaders().getFirst("X-Login-Service-Token"))
                        ? authStatus : 403;
                String token = request.path("token").asText();
                String body = authResponse != null ? authResponse : FIRST.equals(token)
                        ? "{\"active\":true,\"memberId\":\"10071\"}" : SECOND.equals(token)
                        ? "{\"active\":true,\"memberId\":\"10072\"}" : "{\"active\":false}";
                byte[] data = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, data.length);
                exchange.getResponseBody().write(data);
                exchange.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
    }
}
