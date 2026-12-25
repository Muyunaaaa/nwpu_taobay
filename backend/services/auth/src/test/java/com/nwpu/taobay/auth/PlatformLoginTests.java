package com.nwpu.taobay.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import cloud.tianai.captcha.application.vo.ImageCaptchaVO;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.auth.login.LoginSessions;
import com.nwpu.taobay.auth.login.UserCredentialsClient;
import com.nwpu.taobay.auth.merchant.SliderCaptcha;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///auth_platform_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class PlatformLoginTests {
    private static final String SECRET = "platform-test-service-secret-with-32-characters";
    private static final String USERNAME = "operator_61";
    private static final String STAFF = "9007199254740993";
    private static final Instant NOW = Instant.parse("2026-12-05T08:00:00Z");
    private static final String LOGIN = "/mall4cloud_auth/ua/login";
    private static final String GET = "/mall4cloud_auth/ua/captcha/get";
    private static final String CHECK = "/mall4cloud_auth/ua/captcha/check";
    private static final ObjectMapper fixtureJson = new ObjectMapper();
    private static final AtomicBoolean active = new AtomicBoolean(true);
    private static final AtomicInteger remoteStatus = new AtomicInteger(200);
    private static final AtomicInteger passwordCalls = new AtomicInteger();
    private static final AtomicReference<JsonNode> malformedVerify = new AtomicReference<>();
    private static final AtomicReference<JsonNode> malformedInspection = new AtomicReference<>();
    private static final HttpServer shops = startFixture();
    private static GenericContainer<?> redisContainer;
    private final Set<String> keys = ConcurrentHashMap.newKeySet();
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Autowired StringRedisTemplate redis;
    @Autowired LoginSessions members;
    @MockitoSpyBean JdbcTemplate jdbc;
    @MockitoBean Clock clock;
    @MockitoBean SliderCaptcha slider;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("login.service-token", () -> SECRET);
        properties.add(
                "login.platform-url", () -> "http://127.0.0.1:" + shops.getAddress().getPort());
        String host = System.getenv("TAOBAY_TEST_REDIS_HOST");
        int port;
        if (host == null) {
            redisContainer =
                    new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
                            .withExposedPorts(6379);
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
        when(clock.instant()).thenReturn(NOW);
        active.set(true);
        remoteStatus.set(200);
        passwordCalls.set(0);
        malformedVerify.set(null);
        malformedInspection.set(null);
        var image = new ImageCaptchaVO();
        image.setId("slider-61");
        image.setType("SLIDER");
        image.setBackgroundImage("fixture-image");
        when(slider.generate()).thenReturn(image);
        when(slider.verify(eq("slider-61"), any())).thenReturn(true);
        cleanup();
    }

    @AfterEach
    void cleanup() {
        keys.add("platform:login:{" + USERNAME + "}:failures");
        keys.add("platform:login:{" + USERNAME + "}:lease");
        redis.delete(keys);
        keys.clear();
        jdbc.update("DELETE FROM platform_login_audit WHERE staff_id = ?", Long.parseLong(STAFF));
    }

    @AfterAll
    static void closeFixture() {
        shops.stop(0);
        if (redisContainer != null) redisContainer.stop();
    }

    @Test
    void rejectsCorruptedServerSideChallengeAndSessionWithoutIssuingTokens() throws Exception {
        String ticket = passwordTicket();
        redis.opsForHash()
                .put("platform:password-check:{" + ticket.substring(0, 32) + "}", "data", "null");
        assertThat(
                        post(GET, Map.of("actorType", "PLATFORM", "loginTicket", ticket))
                                .getStatusCode()
                                .value())
                .isEqualTo(503);
        assertThat(
                        post(GET, Map.of("actorType", "PLATFORM", "loginTicket", ticket))
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        assertThat(audits()).isZero();

        String token = access(check(captcha(passwordTicket())));
        String key = "platform:session:{" + token.substring(0, 32) + "}";
        for (String data :
                new String[] {
                    "null",
                    "{\"identity\":null,\"absoluteExpiresAt\":9999999999}",
                    "{\"identity\":{\"staffId\":\"bad\",\"shopId\":\"101\",\"credentialVersion\":\"1\"},\"absoluteExpiresAt\":9999999999}"
                }) {
            redis.opsForHash().put(key, "data", data);
            assertThat(session(token).getStatusCode().value()).isEqualTo(503);
        }
    }

    @Test
    void requiresPasswordThenSliderBeforeIssuingPlatformSessionAndAudit() throws Exception {
        var first = begin("密碼!#12");
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(first.getHeaders().getCacheControl()).contains("no-store");
        var body = json.readTree(first.getBody());
        assertThat(body.path("nextAction").asText()).isEqualTo("SLIDER");
        assertThat(body.has("accessToken")).isFalse();
        String ticket = remember("platform:password-check", body.path("loginTicket").asText());
        assertThat(session(ticket).getStatusCode().value()).isEqualTo(401);
        assertThat(audits()).isZero();
        String verification = captcha(ticket);
        assertThat(session(verification).getStatusCode().value()).isEqualTo(401);
        var response = check(verification);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        String token = access(response);
        var session = json.readTree(session(token).getBody());
        assertThat(session.path("actorType").asText()).isEqualTo("PLATFORM");
        assertThat(session.path("staffId").isTextual()).isTrue();
        assertThat(session.path("staffId").asText()).isEqualTo(STAFF);
        assertThat(session.has("shopId")).isFalse();
        assertThat(session.has("member")).isFalse();
        assertThat(audits()).isEqualTo(1);
        var audit =
                jdbc.queryForMap(
                        "SELECT * FROM platform_login_audit WHERE staff_id = ?",
                        Long.parseLong(STAFF));
        assertThat(audit.get("client_ip")).isIn("127.0.0.1", "0:0:0:0:0:0:0:1");
        assertThat(audit.get("device")).isEqualTo("Platform test browser");
        assertThat(
                        redis.opsForHash()
                                .entries("platform:session:{" + token.substring(0, 32) + "}")
                                .toString())
                .doesNotContain(token, "密碼!#12");
    }

    @Test
    void consumesBothTicketsOnceAndRejectsFailedSliderWithoutSession() throws Exception {
        String password = passwordTicket();
        String verification = captcha(password);
        assertThat(
                        post(GET, Map.of("actorType", "PLATFORM", "loginTicket", password))
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        when(slider.verify(eq("slider-61"), any())).thenReturn(false);
        assertThat(check(verification).getStatusCode().value()).isEqualTo(401);
        when(slider.verify(eq("slider-61"), any())).thenReturn(true);
        assertThat(check(verification).getStatusCode().value()).isEqualTo(401);
        assertThat(audits()).isZero();
    }

    @Test
    void concurrentSliderSubmissionIssuesOnlyOneToken() throws Exception {
        String verification = captcha(passwordTicket());
        var workers = Executors.newFixedThreadPool(2);
        try {
            var a = workers.submit(() -> check(verification));
            var b = workers.submit(() -> check(verification));
            var first = a.get(15, TimeUnit.SECONDS);
            var second = b.get(15, TimeUnit.SECONDS);
            assertThat(
                            java.util.List.of(
                                    first.getStatusCode().value(), second.getStatusCode().value()))
                    .containsExactlyInAnyOrder(200, 401);
            access(first.getStatusCode().is2xxSuccessful() ? first : second);
            assertThat(audits()).isEqualTo(1);
        } finally {
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void expiredPasswordAndCaptchaTicketsCannotBeExtended() throws Exception {
        String password = passwordTicket();
        when(clock.instant()).thenReturn(NOW.plusSeconds(121));
        assertThat(
                        post(GET, Map.of("actorType", "PLATFORM", "loginTicket", password))
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        when(clock.instant()).thenReturn(NOW);
        String verification = captcha(passwordTicket());
        when(clock.instant()).thenReturn(NOW.plusSeconds(121));
        assertThat(check(verification).getStatusCode().value()).isEqualTo(401);
        assertThat(audits()).isZero();
    }

    @Test
    void disabledDeletedOrVersionChangedAccountCannotFinishLoginOrUseOldSession() throws Exception {
        String password = passwordTicket();
        active.set(false);
        assertThat(
                        post(GET, Map.of("actorType", "PLATFORM", "loginTicket", password))
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        active.set(true);
        String verification = captcha(passwordTicket());
        active.set(false);
        assertThat(check(verification).getStatusCode().value()).isEqualTo(401);
        active.set(true);
        String token = access(check(captcha(passwordTicket())));
        active.set(false);
        assertThat(session(token).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void dependencyOutageNeverBecomesSuccessfulAuthenticationOrIncorrectPassword()
            throws Exception {
        remoteStatus.set(503);
        assertThat(begin("密碼!#12").getStatusCode().value()).isEqualTo(503);
        assertThat(redis.hasKey("platform:login:{" + USERNAME + "}:failures")).isFalse();
        remoteStatus.set(200);
        String token = access(check(captcha(passwordTicket())));
        remoteStatus.set(503);
        assertThat(session(token).getStatusCode().value()).isEqualTo(503);
    }

    @Test
    void rejectsCoercedOrMismatchedCredentialServiceFields() throws Exception {
        malformedVerify.set(
                json.readTree(
                        "{\"status\":\"VALID\",\"identity\":{\"staffId\":true,\"shopId\":\"101\",\"credentialVersion\":\"1\"}}"));
        assertThat(begin("密碼!#12").getStatusCode().value()).isEqualTo(503);
        for (String invalid : new String[] {"01", "+1", "0", "-1", "9223372036854775808"}) {
            malformedVerify.set(
                    json.valueToTree(
                            Map.of(
                                    "status",
                                    "VALID",
                                    "identity",
                                    Map.of("staffId", invalid, "credentialVersion", "1"))));
            assertThat(begin("密碼!#12").getStatusCode().value()).isEqualTo(503);
        }
        malformedVerify.set(
                json.valueToTree(
                        Map.of(
                                "status",
                                "VALID",
                                "identity",
                                Map.of(
                                        "staffId",
                                        STAFF,
                                        "credentialVersion",
                                        "1",
                                        "shopId",
                                        "101"))));
        assertThat(begin("密碼!#12").getStatusCode().value()).isEqualTo(503);
        malformedVerify.set(null);
        String password = passwordTicket();
        malformedInspection.set(json.readTree("{\"active\":\"true\"}"));
        assertThat(
                        post(GET, Map.of("actorType", "PLATFORM", "loginTicket", password))
                                .getStatusCode()
                                .value())
                .isEqualTo(503);
        malformedInspection.set(null);
        password = passwordTicket();
        malformedInspection.set(
                json.valueToTree(
                        Map.of(
                                "active",
                                true,
                                "identity",
                                Map.of("staffId", "999", "credentialVersion", "1"))));
        assertThat(
                        post(GET, Map.of("actorType", "PLATFORM", "loginTicket", password))
                                .getStatusCode()
                                .value())
                .isEqualTo(503);
    }

    @Test
    void locksFifthFailureWithinTenMinuteWindowWithoutChangingMemberCounters() {
        assertThat(begin("Wrong_61").getStatusCode().value()).isEqualTo(401);
        assertThat(redis.getExpire("platform:login:{" + USERNAME + "}:failures"))
                .isBetween(590L, 600L);
        for (int i = 0; i < 3; i++)
            assertThat(begin("Wrong_61").getStatusCode().value()).isEqualTo(401);
        assertThat(begin("Wrong_61").getStatusCode().value()).isEqualTo(423);
        assertThat(begin("密碼!#12").getStatusCode().value()).isEqualTo(423);
        assertThat(passwordCalls.get()).isEqualTo(5);
        assertThat(redis.getExpire("platform:login:{" + USERNAME + "}:failures"))
                .isBetween(890L, 900L);
    }

    @Test
    void refreshRotatesAndLogoutRevokesOnlyThePlatformFamily() throws Exception {
        String first = access(check(captcha(passwordTicket())));
        var headers = new HttpHeaders();
        headers.setBearerAuth(first);
        var refreshed =
                http.exchange(
                        "/mall4cloud_auth/ua/token/refresh",
                        HttpMethod.POST,
                        new HttpEntity<>(headers),
                        String.class);
        assertThat(refreshed.getStatusCode().value()).isEqualTo(200);
        String next = access(refreshed);
        assertThat(session(first).getStatusCode().value()).isEqualTo(401);
        assertThat(session(next).getStatusCode().value()).isEqualTo(200);
        headers.setBearerAuth(next);
        assertThat(
                        http.exchange(
                                        "/mall4cloud_auth/ua/login_out",
                                        HttpMethod.POST,
                                        new HttpEntity<>(headers),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(204);
        assertThat(session(next).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void separatesMemberAndPlatformInternalInspectionAndRejectsServiceSecretOmission()
            throws Exception {
        String platform = access(check(captcha(passwordTicket())));
        String member =
                remember(
                        "login:session",
                        members.create(
                                        new UserCredentialsClient.Member("10051", "ORDINARY", "0"),
                                        "WEB")
                                .accessToken());
        assertThat(
                        post("/internal/platform-sessions/introspect", Map.of("token", platform))
                                .getStatusCode()
                                .value())
                .isEqualTo(403);
        var headers = new HttpHeaders();
        headers.set("X-Login-Service-Token", SECRET);
        var memberResult =
                http.postForEntity(
                        "/internal/member-sessions/introspect",
                        new HttpEntity<>(Map.of("token", platform), headers),
                        JsonNode.class);
        assertThat(memberResult.getBody().path("active").booleanValue()).isFalse();
        var platformResult =
                http.postForEntity(
                        "/internal/platform-sessions/introspect",
                        new HttpEntity<>(Map.of("token", member), headers),
                        JsonNode.class);
        assertThat(platformResult.getBody().path("active").booleanValue()).isFalse();
        platformResult =
                http.postForEntity(
                        "/internal/platform-sessions/introspect",
                        new HttpEntity<>(Map.of("token", platform), headers),
                        JsonNode.class);
        assertThat(platformResult.getBody().at("/identity/staffId").asText()).isEqualTo(STAFF);
    }

    @Test
    void auditFailureDoesNotIssueSessionAndConsumedChallengeCannotBeRetried() throws Exception {
        String ticket = captcha(passwordTicket());
        doThrow(new DataAccessResourceFailureException("test audit outage"))
                .when(jdbc)
                .update(
                        startsWith("INSERT INTO platform_login_audit"),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any());
        assertThat(check(ticket).getStatusCode().value()).isEqualTo(503);
        assertThat(check(ticket).getStatusCode().value()).isEqualTo(401);
        assertThat(audits()).isZero();
    }

    @Test
    void expiryDuringSliderVerificationLeavesNoSuccessfulLoginAudit() throws Exception {
        String ticket = captcha(passwordTicket());
        when(slider.verify(eq("slider-61"), any()))
                .thenAnswer(
                        call -> {
                            when(clock.instant()).thenReturn(NOW.plusSeconds(121));
                            return true;
                        });
        assertThat(check(ticket).getStatusCode().value()).isEqualTo(401);
        assertThat(audits()).isZero();
    }

    @Test
    void expiryDuringAuditWriteRollsBackTheSuccessfulLoginAudit() throws Exception {
        String ticket = captcha(passwordTicket());
        doAnswer(
                        call -> {
                            Object result = call.callRealMethod();
                            when(clock.instant()).thenReturn(NOW.plusSeconds(121));
                            return result;
                        })
                .when(jdbc)
                .update(
                        startsWith("INSERT INTO platform_login_audit"),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any());
        assertThat(check(ticket).getStatusCode().value()).isEqualTo(401);
        assertThat(audits()).isZero();
    }

    @Test
    void rejectsAmbiguousRealmsAndNonStringLoginFieldsBeforeCallingCredentials() {
        assertThat(
                        post(LOGIN, Map.of("username", USERNAME, "password", "密碼!#12"))
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(
                        post(
                                        LOGIN,
                                        Map.of(
                                                "actorType",
                                                "PLATFORM",
                                                "username",
                                                USERNAME,
                                                "password",
                                                true))
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(
                        post(
                                        LOGIN,
                                        Map.of(
                                                "actorType",
                                                "PLATFORM",
                                                "username",
                                                USERNAME,
                                                "phone",
                                                "13800000001",
                                                "password",
                                                "密碼!#12"))
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(passwordCalls.get()).isZero();
    }

    @Test
    void platformPasswordRulesAllowNumericSymbolsAndUnicodeButEnforceCodepointLengths() {
        for (String password : new String[] {"123456", "!@#$%^", "😀".repeat(6), "😀".repeat(16)}) {
            int before = passwordCalls.get();
            assertThat(begin(password).getStatusCode().value()).isEqualTo(401);
            assertThat(passwordCalls.get()).isEqualTo(before + 1);
        }
        for (String password : new String[] {"12345", "😀".repeat(17)}) {
            assertThat(begin(password).getStatusCode().value()).isEqualTo(400);
        }
        for (String username : new String[] {"123456", "abc", "a".repeat(17), "操作员"}) {
            assertThat(
                            post(
                                            LOGIN,
                                            Map.of(
                                                    "actorType",
                                                    "PLATFORM",
                                                    "username",
                                                    username,
                                                    "password",
                                                    "密碼!#12"))
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        }
    }

    @Test
    void platformTicketsNeverEnterMerchantFlowAndMerchantTokensNeverInspectAsPlatform()
            throws Exception {
        String password = passwordTicket();
        assertThat(post(GET, Map.of("loginTicket", password)).getStatusCode().value())
                .isEqualTo(401);
        String token = access(check(captcha(password)));
        var headers = new HttpHeaders();
        headers.set("X-Login-Service-Token", SECRET);
        var merchant =
                http.postForEntity(
                        "/internal/merchant-sessions/introspect",
                        new HttpEntity<>(Map.of("token", token), headers),
                        JsonNode.class);
        assertThat(merchant.getBody().path("active").booleanValue()).isFalse();
    }

    private ResponseEntity<String> begin(String password) {
        return post(
                LOGIN, Map.of("actorType", "PLATFORM", "username", USERNAME, "password", password));
    }

    private String passwordTicket() throws Exception {
        var result = begin("密碼!#12");
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        return remember(
                "platform:password-check",
                json.readTree(result.getBody()).path("loginTicket").asText());
    }

    private String captcha(String ticket) throws Exception {
        var result = post(GET, Map.of("actorType", "PLATFORM", "loginTicket", ticket));
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        return remember(
                "platform:captcha-check",
                json.readTree(result.getBody()).path("verificationTicket").asText());
    }

    private ResponseEntity<String> check(String ticket) {
        return post(
                CHECK,
                Map.of(
                        "actorType",
                        "PLATFORM",
                        "verificationTicket",
                        ticket,
                        "track",
                        Map.of("fixture", true)));
    }

    private String access(ResponseEntity<String> response) throws Exception {
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return remember(
                "platform:session", json.readTree(response.getBody()).path("accessToken").asText());
    }

    private String remember(String realm, String token) {
        keys.add(realm + ":{" + token.substring(0, 32) + "}");
        return token;
    }

    private long audits() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM platform_login_audit WHERE staff_id = ?",
                Long.class,
                Long.parseLong(STAFF));
    }

    private ResponseEntity<String> session(String token) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(
                "/mall4cloud_auth/a/session",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);
    }

    private ResponseEntity<String> post(String path, Object body) {
        var headers = new HttpHeaders();
        headers.set("User-Agent", "Platform test browser");
        headers.set("X-Forwarded-For", "203.0.113.99");
        return http.postForEntity(path, new HttpEntity<>(body, headers), String.class);
    }

    private static HttpServer startFixture() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/internal/",
                    exchange -> {
                        try {
                            if (!SECRET.equals(
                                    exchange.getRequestHeaders()
                                            .getFirst("X-Login-Service-Token"))) {
                                exchange.sendResponseHeaders(403, -1);
                                return;
                            }
                            if (remoteStatus.get() != 200) {
                                exchange.sendResponseHeaders(remoteStatus.get(), -1);
                                return;
                            }
                            var request = fixtureJson.readTree(exchange.getRequestBody());
                            var identity = Map.of("staffId", STAFF, "credentialVersion", "1");
                            Object result;
                            if (exchange.getRequestURI().getPath().endsWith("/verify")) {
                                passwordCalls.incrementAndGet();
                                boolean correct =
                                        USERNAME.equals(request.path("username").asText())
                                                && "密碼!#12"
                                                        .equals(request.path("password").asText());
                                result =
                                        malformedVerify.get() != null
                                                ? malformedVerify.get()
                                                : correct
                                                        ? Map.of(
                                                                "status",
                                                                "VALID",
                                                                "identity",
                                                                identity)
                                                        : fixtureJson.readTree(
                                                                "{\"status\":\"INVALID\",\"identity\":null}");
                            } else {
                                result =
                                        malformedInspection.get() != null
                                                ? malformedInspection.get()
                                                : active.get()
                                                        ? Map.of(
                                                                "active",
                                                                true,
                                                                "identity",
                                                                identity)
                                                        : fixtureJson.readTree(
                                                                "{\"active\":false,\"identity\":null}");
                            }
                            byte[] bytes = fixtureJson.writeValueAsBytes(result);
                            exchange.getResponseHeaders().set("Content-Type", "application/json");
                            exchange.sendResponseHeaders(200, bytes.length);
                            exchange.getResponseBody().write(bytes);
                        } finally {
                            exchange.close();
                        }
                    });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }
}
