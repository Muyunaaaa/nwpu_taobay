package com.nwpu.taobay.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.user.account.MemberAccounts;
import com.nwpu.taobay.user.address.MemberAddresses;
import com.nwpu.taobay.user.profile.MemberProfiles;
import com.nwpu.taobay.user.registration.LeafClient;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MemberAuthorizationTests {
    private static final String PROFILE = "/mall4cloud_user/a/user/ma/user_detail_info";
    private static final String ADDRESSES = "/mall4cloud_user/user_addr/list";
    private static final String SERVICE_TOKEN = "independent-member-session-service-token-32chars";
    private static final String FIRST = "a".repeat(32) + "." + "b".repeat(64);
    private static final String SECOND = "c".repeat(32) + "." + "d".repeat(64);
    private static final AtomicInteger calls = new AtomicInteger();
    private static final String CREATE = "/mall4cloud_user/user_addr";
    private static final String VALID = """
            {"recipient":" 甲 ","phone":"13800000001","districtId":"610116","detail":"测试路一号"}""";
    private static volatile int authStatus = 200;
    private static volatile String authResponse;
    private static final HttpServer auth = startAuth();
    @Autowired TestRestTemplate http;
    @Autowired MemberAccounts accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @MockitoBean LeafClient leaf;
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
    void createsOnlyForTheVerifiedMemberAndReturnsAStringId() throws Exception {
        when(leaf.nextId("member_address")).thenReturn("9007199254740993");
        var response = create(CREATE, VALID, FIRST);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getBody()).isEqualTo("{\"addressId\":\"9007199254740993\"}");
        var saved = mapper.readTree(get(ADDRESSES, FIRST).getBody()).get(0);
        assertThat(saved.path("addressId").textValue()).isEqualTo("9007199254740993");
        assertThat(saved.path("recipient").textValue()).isEqualTo("甲");
        assertThat(saved.path("detail").textValue()).isEqualTo("测试路一号");
        assertThat(saved.path("phone").textValue()).isEqualTo("13800000001");
        assertThat(saved.path("districtId").textValue()).isEqualTo("610116");
        assertThat(get(ADDRESSES, SECOND).getBody()).isEqualTo("[]");
    }

    @Test
    void rejectsInvalidCreationBeforeAllocatingAnId() {
        assertThat(create(CREATE, VALID, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(create(CREATE + "?memberId=10072", VALID, FIRST).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        for (String body : new String[]{"null", "{}", VALID + "{}", VALID.replace("甲", "\u200b"),
                VALID.replace("甲", "甲".repeat(65)), VALID.replace("测试路一号", "路".repeat(256)),
                VALID.replace("13800000001", "not-a-phone"), VALID.replace("\"610116\"", "610116"),
                VALID.replace("{", "{\"memberId\":\"10072\","), VALID.replace("{", "{\"detail\":\"extra\",")}) {
            assertThat(create(CREATE, body, FIRST).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(create(CREATE, VALID.replace("甲", "a".repeat(8192)), FIRST).getStatusCode())
                .isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        for (String code : new String[]{"610100", "710000", "999999", "320611"}) {
            assertThat(create(CREATE, VALID.replace("610116", code), FIRST).getStatusCode())
                    .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        }
        verifyNoInteractions(leaf);
        assertThat(get(ADDRESSES, FIRST).getBody()).isEqualTo("[]");
    }

    @Test
    void rechecksParentStatusAfterAllocation() {
        when(leaf.nextId("member_address")).thenAnswer(call -> {
            jdbc.update("UPDATE area SET status = 'UNSUPPORTED' WHERE id = 610100");
            return "41";
        });
        try {
            assertThat(create(CREATE, VALID, FIRST).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(get(ADDRESSES, FIRST).getBody()).isEqualTo("[]");
        } finally {
            jdbc.update("UPDATE area SET status = 'ACTIVE' WHERE id = 610100");
        }
    }

    @Test
    void refusesToSaveIfTheAccountWasDisabledDuringAllocation() {
        when(leaf.nextId("member_address")).thenAnswer(call -> {
            jdbc.update("UPDATE member_account SET status = 'DISABLED' WHERE id = 10071");
            return "43";
        });
        assertThat(create(CREATE, VALID, FIRST).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_address WHERE member_id = 10071",
                Integer.class)).isZero();
    }

    @Test
    void rejectsBadLeafIdsAndNeverOverwritesAnExistingAddress() {
        when(leaf.nextId("member_address")).thenReturn("0", "9223372036854775808", "42", "42");
        assertThat(create(CREATE, VALID, FIRST).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(create(CREATE, VALID, FIRST).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(create(CREATE, VALID, FIRST).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(create(CREATE, VALID, SECOND).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(get(ADDRESSES, SECOND).getBody()).isEqualTo("[]");
        assertThat(get(ADDRESSES, FIRST).getBody()).contains("\"addressId\":\"42\"");
    }

    private ResponseEntity<String> create(String path, String body, String token) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        headers.set("X-Member-Id", "10072");
        return http.postForEntity(path, new HttpEntity<>(body, headers), String.class);
    }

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
