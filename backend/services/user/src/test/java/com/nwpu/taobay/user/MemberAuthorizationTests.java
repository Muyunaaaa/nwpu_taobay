package com.nwpu.taobay.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.user.account.MemberAccounts;
import com.nwpu.taobay.user.address.MemberAddresses;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MemberAuthorizationTests {
    private static final String PROFILE = "/mall4cloud_user/a/user/ma/user_detail_info";
    private static final String ADDRESS = "/mall4cloud_user/user_addr";
    private static final String ADDRESSES = ADDRESS + "/list";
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
    @Autowired ObjectMapper mapper;
    @MockitoSpyBean MemberAddresses addresses;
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
    void clear() {
        jdbc.update("DELETE FROM member_address WHERE member_id IN (10071, 10072)");
        jdbc.update("DELETE FROM member_account WHERE id IN (10071, 10072)");
    }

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
    void listsOnlyOwnedAddressesByDescendingIdIgnoringIdentityHeaders() throws Exception {
        jdbc.update("""
                INSERT INTO member_address (id, member_id, recipient, phone, district_id, detail) VALUES
                (20, 10071, '甲', '13800000001', 610116, '测试路一号'),
                (30, 10072, '乙', '13800000002', 610116, '测试路二号'),
                (9007199254740993, 10071, '丙', '13800000003', 610116, '测试路三号')
                """);
        var first = get(ADDRESSES, FIRST);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getHeaders().getCacheControl()).contains("no-store");
        var list = mapper.readTree(first.getBody());
        assertThat(list.size()).isEqualTo(2);
        assertThat(list.get(0)).isEqualTo(mapper.readTree("""
                {"addressId":"9007199254740993","recipient":"丙","phone":"13800000003",
                 "provinceId":"610000","provinceName":"陕西省","cityId":"610100","cityName":"西安市",
                 "districtId":"610116","districtName":"长安区","detail":"测试路三号","supported":true}
                """));
        assertThat(list.get(1).path("addressId").asText()).isEqualTo("20");
        var second = mapper.readTree(get(ADDRESSES, SECOND).getBody());
        assertThat(second.size()).isOne();
        assertThat(second.get(0).path("addressId").asText()).isEqualTo("30");
    }

    @Test
    void detailMatchesTheRequestedListEntryAndHidesOtherMembersAddresses() throws Exception {
        jdbc.update("""
                INSERT INTO member_address (id, member_id, recipient, phone, district_id, detail) VALUES
                (9007199254740993, 10071, '甲', '13800000001', 610116, '测试路一号'),
                (9007199254740994, 10071, '乙', '13800000002', 610116, '测试路二号')
                """);
        String path = ADDRESS + "?addressId=9007199254740993";
        var detail = get(path, FIRST);
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detail.getHeaders().getCacheControl()).contains("no-store");
        var list = mapper.readTree(get(ADDRESSES, FIRST).getBody());
        assertThat(mapper.readTree(detail.getBody())).isEqualTo(list.get(1));
        assertThat(get(path, SECOND).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(ADDRESS + "?addressId=9223372036854775807", FIRST).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(path, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void detailAcceptsOnlyOneCanonicalPositiveAddressId() {
        for (String query : new String[]{"", "?addressId", "?addressId=", "?addressId=-1", "?addressId=0",
                "?addressId=01", "?addressId=+1", "?addressId=1.0", "?addressId=9223372036854775808",
                "?addressId=1&addressId=1", "?addressId=1&memberId=10072", "?id=1"}) {
            assertThat(get(ADDRESS + query, FIRST).getStatusCode()).as(query).isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void detailDistinguishesDatabaseFailureFromMissingAddress() {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("private details"))
                .when(addresses).find(10071L, 40L);
        var failure = get(ADDRESS + "?addressId=40", FIRST);
        assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(failure.getBody()).doesNotContain("private details");
    }

    @Test
    void emptyAddressListRequiresActiveSessionAndAcceptsNoSelectors() {
        assertThat(get(ADDRESSES, FIRST).getBody()).isEqualTo("[]");
        for (String query : new String[]{"?memberId=10072", "?userId=10072", "?addressId=20", "?extra="}) {
            assertThat(get(ADDRESSES + query, FIRST).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        jdbc.update("UPDATE member_account SET status = 'DISABLED' WHERE id = 10071");
        assertThat(get(ADDRESSES, FIRST).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void savedAddressTracksAreaStatusAndRequiresADistrict() throws Exception {
        String insert = """
                INSERT INTO member_address (id, member_id, recipient, phone, district_id, detail)
                VALUES (40, 10071, '甲', '13800000001', ?, '测试路一号')
                """;
        assertThatThrownBy(() -> jdbc.update(insert, 610100))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .hasMessageContaining("fk_address_district");
        jdbc.update(insert, 610116);
        try {
            jdbc.update("UPDATE area SET status = 'UNSUPPORTED' WHERE id = 610100");
            var saved = mapper.readTree(get(ADDRESSES, FIRST).getBody()).get(0);
            assertThat(saved.path("addressId").asText()).isEqualTo("40");
            assertThat(saved.path("supported").booleanValue()).isFalse();
            assertThat(mapper.readTree(get(ADDRESS + "?addressId=40", FIRST).getBody())).isEqualTo(saved);
        } finally {
            jdbc.update("UPDATE area SET status = 'ACTIVE' WHERE id = 610100");
        }
        assertThat(mapper.readTree(get(ADDRESSES, FIRST).getBody()).get(0).path("supported").booleanValue()).isTrue();
    }

    @Test
    void addressReadFailureDoesNotReturnAnEmptyListOrExposeDetails() {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("private details"))
                .when(addresses).list(10071L);
        var failure = get(ADDRESSES, FIRST);
        assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(failure.getBody()).doesNotContain("private details");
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
        assertThat(get(ADDRESSES, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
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
