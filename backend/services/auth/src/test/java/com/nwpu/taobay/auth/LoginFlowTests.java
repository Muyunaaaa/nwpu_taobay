package com.nwpu.taobay.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoginFlowTests {
    private static final String PHONE = "13800000051";
    private static final String TOKEN = "login-test-service-token-independent-32-chars";
    private static final AtomicInteger calls = new AtomicInteger();
    private static final AtomicInteger remoteStatus = new AtomicInteger(200);
    private static final Set<String> sessionKeys = ConcurrentHashMap.newKeySet();
    private static final HttpServer users = startUserFixture();
    private static GenericContainer<?> redisContainer;
    @Autowired TestRestTemplate http;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired com.nwpu.taobay.auth.login.LoginAttempts attempts;
    @MockitoBean Clock clock;
    @MockitoSpyBean com.nwpu.taobay.auth.login.LoginSessions sessions;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("login.service-token", () -> TOKEN);
        properties.add("login.user-url", () -> "http://127.0.0.1:" + users.getAddress().getPort());
        String host = System.getenv("TAOBAY_TEST_REDIS_HOST");
        int port;
        if (host == null) {
            redisContainer = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);
            redisContainer.start();
            host = redisContainer.getHost();
            port = redisContainer.getMappedPort(6379);
        } else port = Integer.parseInt(System.getenv("TAOBAY_TEST_REDIS_PORT"));
        String redisHost = host;
        properties.add("spring.data.redis.host", () -> redisHost);
        properties.add("spring.data.redis.port", () -> port);
    }

    @BeforeEach
    void prepare() {
        when(clock.instant()).thenReturn(Instant.parse("2026-12-05T08:00:00Z"));
        calls.set(0);
        remoteStatus.set(200);
        clear();
    }

    @AfterEach
    void clear() {
        redis.delete("login:{" + PHONE + "}:failures");
        redis.delete("login:{" + PHONE + "}:lease");
        if (!sessionKeys.isEmpty()) redis.delete(sessionKeys);
        sessionKeys.clear();
        jdbc.update("DELETE FROM member_login_audit WHERE member_id = 10051");
    }

    @AfterAll
    static void stop() {
        users.stop(0);
        if (redisContainer != null) redisContainer.stop();
    }

    @Test
    void logsInWithMembershipSnapshotAndAuditsPeerWithoutTrustingForwardedHeaders() throws Exception {
        var response = login("Good123!");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        JsonNode body = json.readTree(response.getBody());
        String token = body.path("accessToken").asText();
        assertThat(token).matches("[a-f0-9]{32}\\.[a-f0-9]{64}");
        assertThat(body.path("session").path("member").path("memberId").asText()).isEqualTo("10051");
        assertThat(body.path("session").path("member").path("membershipLevel").asText()).isEqualTo("ORDINARY");
        assertThat(body.path("session").path("member").path("points").asText()).isEqualTo("0");
        assertThat(body.path("session").path("channel").asText()).isEqualTo("MOBILE");
        assertThat(body.path("expiresIn").asLong()).isEqualTo(900);
        var stored = redis.opsForHash().entries(sessionKey(token));
        assertThat(stored.toString()).doesNotContain(token, "Good123!");
        assertThat(session(token).getStatusCode()).isEqualTo(HttpStatus.OK);
        var audit = jdbc.queryForMap("SELECT * FROM member_login_audit WHERE member_id = 10051");
        assertThat(audit.get("client_ip")).isNotEqualTo("198.51.100.99");
        assertThat(audit.get("device")).isEqualTo("Android Mobile Test");
        assertThat(audit.get("login_channel")).isEqualTo("MOBILE");
        assertThat(session(token + "a").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void fifthWrongPasswordLocksForFifteenMinutesIncludingCorrectPassword() throws Exception {
        for (int i = 0; i < 4; i++) assertThat(login("Wrong123!").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(login("Wrong123!").getStatusCode()).isEqualTo(HttpStatus.LOCKED);
        assertThat(redis.getExpire("login:{" + PHONE + "}:failures")).isBetween(890L, 900L);
        assertThat(login("Good123!").getStatusCode()).isEqualTo(HttpStatus.LOCKED);
        assertThat(calls.get()).isEqualTo(5);
        redis.expire("login:{" + PHONE + "}:failures", Duration.ZERO);
        assertThat(login("Good123!").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void successfulPasswordResetsConsecutiveFailuresAndDependencyErrorsDoNotCount() throws Exception {
        for (int i = 0; i < 4; i++) login("Wrong123!");
        remoteStatus.set(503);
        assertThat(login("Good123!").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(redis.opsForValue().get("login:{" + PHONE + "}:failures")).isEqualTo("4");
        remoteStatus.set(200);
        assertThat(login("Good123!").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(login("Wrong123!").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(redis.opsForValue().get("login:{" + PHONE + "}:failures")).isEqualTo("1");
    }

    @Test
    void expiredLeasesCannotResetAnotherAttemptOrIssueTokens() throws Exception {
        redis.opsForValue().set("login:{" + PHONE + "}:lease", "another-attempt", Duration.ofSeconds(15));
        assertThat(login("Good123!").getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(calls.get()).isZero();
        redis.delete("login:{" + PHONE + "}:lease");
        String lease = attempts.begin(PHONE);
        redis.opsForValue().set("login:{" + PHONE + "}:lease", "new-owner", Duration.ofSeconds(15));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> attempts.finish(PHONE, lease, "VALID"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        attempts.release(PHONE, lease);
        assertThat(redis.opsForValue().get("login:{" + PHONE + "}:lease")).isEqualTo("new-owner");
    }

    @Test
    void refreshRotatesAtomicallyAndLogoutRevokesTheSession() throws Exception {
        String first = json.readTree(login("Good123!").getBody()).path("accessToken").asText();
        var refreshed = authorized("/mall4cloud_auth/ua/token/refresh", first, HttpMethod.POST);
        assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
        String second = json.readTree(refreshed.getBody()).path("accessToken").asText();
        assertThat(second).isNotEqualTo(first);
        assertThat(session(first).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(authorized("/mall4cloud_auth/ua/token/refresh", first, HttpMethod.POST).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(session(second).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(authorized("/mall4cloud_auth/ua/login_out", second, HttpMethod.POST).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(session(second).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void concurrentRefreshHasOneWinnerAndExpiryIsEnforced() throws Exception {
        String token = json.readTree(login("Good123!").getBody()).path("accessToken").asText();
        var workers = Executors.newFixedThreadPool(2);
        try {
            var task = (java.util.concurrent.Callable<ResponseEntity<String>>) () ->
                    authorized("/mall4cloud_auth/ua/token/refresh", token, HttpMethod.POST);
            var first = workers.submit(task);
            var second = workers.submit(task);
            var a = first.get(10, TimeUnit.SECONDS);
            var b = second.get(10, TimeUnit.SECONDS);
            assertThat((a.getStatusCode() == HttpStatus.OK) ^ (b.getStatusCode() == HttpStatus.OK)).isTrue();
            String current = json.readTree(a.getStatusCode() == HttpStatus.OK ? a.getBody() : b.getBody())
                    .path("accessToken").asText();
            when(clock.instant()).thenReturn(Instant.parse("2026-12-06T08:00:00Z"));
            assertThat(session(current).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        } finally { workers.shutdownNow(); }
    }

    @Test
    void expiredRedisTokenCannotAuthenticateOrRefresh() throws Exception {
        String token = json.readTree(login("Good123!").getBody()).path("accessToken").asText();
        assertThat(redis.getExpire(sessionKey(token))).isBetween(890L, 900L);
        redis.expire(sessionKey(token), Duration.ZERO);
        assertThat(session(token).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(authorized("/mall4cloud_auth/ua/token/refresh", token, HttpMethod.POST).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void failedAuditDoesNotIssueASession() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("test outage"))
                .when(jdbc).update(org.mockito.ArgumentMatchers.startsWith("INSERT INTO member_login_audit"),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        var response = login("Good123!");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).doesNotContain("accessToken");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_login_audit WHERE member_id = 10051", Long.class))
                .isZero();
        assertThat(redis.hasKey("login:{" + PHONE + "}:lease")).isFalse();
    }

    @Test
    void sessionStorageFailureReturnsServiceUnavailableInsteadOfServerError() {
        String token = "a".repeat(32) + "." + "b".repeat(64);
        org.mockito.Mockito.doThrow(new org.springframework.security.oauth2.server.resource.introspection
                .OAuth2IntrospectionException("test storage failure")).when(sessions).introspect(token);
        var response = session(token);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).contains("Session storage unavailable");
    }

    @Test
    void internalSessionInspectionRequiresServiceSecretAndTracksRotationRevocationAndExpiry() throws Exception {
        String first = json.readTree(login("Good123!").getBody()).path("accessToken").asText();
        assertThat(inspect(first, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(inspect(first, "wrong-secret").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var active = inspect(first, TOKEN);
        assertThat(active.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(active.getHeaders().getCacheControl()).contains("no-store");
        assertThat(active.getBody()).contains("\"active\":true", "\"memberId\":\"10051\"")
                .doesNotContain(first, "Good123!");
        String second = json.readTree(authorized("/mall4cloud_auth/ua/token/refresh", first, HttpMethod.POST)
                .getBody()).path("accessToken").asText();
        assertThat(inspect(first, TOKEN).getBody()).contains("\"active\":false");
        assertThat(inspect(second, TOKEN).getBody()).contains("\"active\":true");
        authorized("/mall4cloud_auth/ua/login_out", second, HttpMethod.POST);
        assertThat(inspect(second, TOKEN).getBody()).contains("\"active\":false");
        String expiring = json.readTree(login("Good123!").getBody()).path("accessToken").asText();
        redis.expire(sessionKey(expiring), Duration.ZERO);
        assertThat(inspect(expiring, TOKEN).getBody()).contains("\"active\":false");
        assertThat(inspect("invalid", TOKEN).getBody()).contains("\"active\":false");
    }

    @Test
    void internalInspectionReportsStorageOutageWithoutClaimingTokenIsInactive() {
        String token = "a".repeat(32) + "." + "b".repeat(64);
        org.mockito.Mockito.doThrow(new org.springframework.security.oauth2.server.resource.introspection
                .OAuth2IntrospectionException("test storage failure")).when(sessions).introspect(token);
        assertThat(inspect(token, TOKEN).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private ResponseEntity<String> inspect(String token, String secret) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (secret != null) headers.set("X-Login-Service-Token", secret);
        return http.exchange("/internal/member-sessions/introspect", HttpMethod.POST,
                new HttpEntity<>(Map.of("token", token), headers), String.class);
    }

    @Test
    void validatesBeforeCallingUserAndRejectsMissingTokens() {
        assertThat(http.postForEntity("/mall4cloud_auth/ua/login", Map.of("phone", "123", "password", "x"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(calls.get()).isZero();
        assertThat(session("invalid").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.getForEntity("/mall4cloud_auth/a/session", String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private ResponseEntity<String> login(String password) throws Exception {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("User-Agent", "Android Mobile Test");
        headers.set("X-Forwarded-For", "198.51.100.99");
        var response = http.exchange("/mall4cloud_auth/ua/login", HttpMethod.POST,
                new HttpEntity<>(Map.of("phone", PHONE, "password", password), headers), String.class);
        if (response.getStatusCode() == HttpStatus.OK) {
            sessionKeys.add(sessionKey(json.readTree(response.getBody()).path("accessToken").asText()));
        }
        return response;
    }

    private ResponseEntity<String> session(String token) {
        return authorized("/mall4cloud_auth/a/session", token, HttpMethod.GET);
    }

    private ResponseEntity<String> authorized(String path, String token, HttpMethod method) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, method, new HttpEntity<>(headers), String.class);
    }

    private static String sessionKey(String token) { return "login:session:{" + token.substring(0,32) + "}"; }

    private static HttpServer startUserFixture() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/internal/member-credentials/verify", exchange -> {
                calls.incrementAndGet();
                var body = new ObjectMapper().readTree(exchange.getRequestBody());
                int status = TOKEN.equals(exchange.getRequestHeaders().getFirst("X-Login-Service-Token"))
                        ? remoteStatus.get() : 403;
                String result = "Good123!".equals(body.path("password").asText())
                        ? "{\"status\":\"VALID\",\"member\":{\"memberId\":\"10051\",\"membershipLevel\":\"ORDINARY\",\"points\":\"0\"}}"
                        : "{\"status\":\"INVALID\",\"member\":null}";
                byte[] data = result.getBytes(java.nio.charset.StandardCharsets.UTF_8);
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
