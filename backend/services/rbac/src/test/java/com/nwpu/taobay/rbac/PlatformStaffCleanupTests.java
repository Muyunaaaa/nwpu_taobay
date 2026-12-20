package com.nwpu.taobay.rbac;

import static org.assertj.core.api.Assertions.assertThat;

import com.nwpu.taobay.rbac.cleanup.PlatformStaffCleanup;
import com.nwpu.taobay.rbac.platform.PlatformIdentity;
import com.nwpu.taobay.rbac.platform.PlatformPermissions;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@ActiveProfiles("rbac-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///rbac_platform_cleanup_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test",
            "login.service-token=rbac-cleanup-test-only-secret-00000000000"
        })
class PlatformStaffCleanupTests {
    private static final String SECRET = "rbac-cleanup-test-only-secret-00000000000";
    private static final AtomicInteger upstreamStatus = new AtomicInteger(200);
    private static final AtomicInteger calls = new AtomicInteger();
    private static final AtomicReference<String> upstreamBody =
            new AtomicReference<>("{\"exists\":false}");
    private static final AtomicReference<String> requestBody = new AtomicReference<>();
    private static final HttpServer platform = server();
    @Autowired JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @Autowired PlatformStaffCleanup cleanup;
    @Autowired PlatformPermissions permissions;
    private final PlatformIdentity operator = new PlatformIdentity("1001", "1");

    private static HttpServer server() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/internal/platform-staff/exists",
                    exchange -> {
                        calls.incrementAndGet();
                        requestBody.set(
                                new String(
                                        exchange.getRequestBody().readAllBytes(),
                                        StandardCharsets.UTF_8));
                        int status =
                                SECRET.equals(
                                                        exchange.getRequestHeaders()
                                                                .getFirst("X-Login-Service-Token"))
                                                && exchange.getRequestMethod().equals("POST")
                                        ? upstreamStatus.get()
                                        : 403;
                        byte[] response = upstreamBody.get().getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(status, response.length);
                        exchange.getResponseBody().write(response);
                        exchange.close();
                    });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    @DynamicPropertySource
    static void platform(DynamicPropertyRegistry properties) {
        properties.add("PLATFORM_URL", () -> "http://127.0.0.1:" + platform.getAddress().getPort());
    }

    @AfterAll
    static void close() {
        platform.stop(0);
    }

    @BeforeEach
    void setup() {
        db.execute("DROP TRIGGER IF EXISTS cleanup_audit_failure");
        for (String table :
                List.of(
                        "platform_staff_role",
                        "platform_role_resource",
                        "platform_role_menu",
                        "platform_role",
                        "platform_resource",
                        "platform_menu",
                        "platform_permission_audit",
                        "platform_staff_tombstone",
                        "platform_permission_lock")) {
            if (table.equals("platform_menu")) db.update("UPDATE platform_menu SET parent_id=NULL");
            db.update("DELETE FROM " + table);
        }
        db.update(
                "INSERT INTO platform_menu"
                        + " VALUES(1,NULL,'fixture','Fixture','/fixture','fixture/index',1,0,1)");
        db.update(
                "INSERT INTO platform_resource VALUES(11,1,'Delete"
                    + " role','platform:role:delete','/mall4cloud_rbac/role','DELETE'),(12,1,'Assign"
                    + " staff','platform:staff:assign','/internal/platform-staff/roles','PUT')");
        db.update(
                "INSERT INTO platform_role(role_id,name,remark)"
                        + " VALUES(201,'Operator',''),(202,'Target','')");
        db.update("INSERT INTO platform_role_menu VALUES(201,1)");
        db.update("INSERT INTO platform_role_resource VALUES(201,11),(201,12)");
        db.update("INSERT INTO platform_staff_role VALUES(1001,201),(2002,202)");
        calls.set(0);
        upstreamStatus.set(200);
        upstreamBody.set("{\"exists\":false}");
    }

    private ResponseEntity<Map> post(Object body, String secret) {
        HttpHeaders headers = new HttpHeaders();
        if (secret != null) headers.set("X-Login-Service-Token", secret);
        return http.postForEntity(
                "/internal/platform-staff/cleanup", new HttpEntity<>(body, headers), Map.class);
    }

    private Map<String, String> request() {
        return Map.of("staffId", "2002", "operatorId", "1001");
    }

    private int count(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @Test
    void protectedEndpointRequiresBothCanonicalStringIdsBeforeContactingPlatform() {
        assertThat(post(request(), null).getStatusCode().value()).isEqualTo(403);
        assertThat(post(request(), "wrong").getStatusCode().value()).isEqualTo(403);
        for (Object id : List.of("01", "+1", "0", "-1", "9223372036854775808", 2002, true)) {
            assertThat(
                            post(Map.of("staffId", id, "operatorId", "1001"), SECRET)
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
            assertThat(
                            post(Map.of("staffId", "2002", "operatorId", id), SECRET)
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        }
        assertThat(post(Map.of("staffId", "2002"), SECRET).getStatusCode().value()).isEqualTo(400);
        assertThat(calls).hasValue(0);
        assertThat(count("platform_staff_role")).isEqualTo(2);
    }

    @Test
    void enabledOrDisabledExistingStaffCannotBeCleaned() {
        // Existence deliberately says nothing about enabled state: both must conflict.
        upstreamBody.set("{\"exists\":true}");
        assertThat(post(request(), SECRET).getStatusCode().value()).isEqualTo(409);
        assertThat(post(request(), SECRET).getStatusCode().value()).isEqualTo(409);
        assertThat(count("platform_staff_tombstone")).isZero();
        assertThat(count("platform_staff_role")).isEqualTo(2);
    }

    @Test
    void dependencyFailureAndMalformedResponseFailClosed() {
        upstreamStatus.set(503);
        assertThat(post(request(), SECRET).getStatusCode().value()).isEqualTo(503);
        upstreamStatus.set(200);
        for (String response :
                List.of(
                        "{}",
                        "null",
                        "[]",
                        "{\"exists\":\"false\"}",
                        "{\"exists\":0}",
                        "not-json")) {
            upstreamBody.set(response);
            assertThat(post(request(), SECRET).getStatusCode().value()).isEqualTo(503);
        }
        assertThat(count("platform_staff_tombstone")).isZero();
        assertThat(count("platform_staff_role")).isEqualTo(2);
    }

    @Test
    void cleanupIsIdempotentAuditsActualActorAndLeavesRolesDeletable() {
        ResponseEntity<Map> response = post(request(), SECRET);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsEntry("cleaned", true);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(requestBody.get()).isEqualTo("{\"staffId\":\"2002\"}");
        assertThat(post(request(), SECRET).getStatusCode().value()).isEqualTo(200);
        assertThat(count("platform_staff_tombstone")).isEqualTo(1);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_staff_role WHERE staff_id=2002",
                                Integer.class))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_role WHERE role_id=202",
                                Integer.class))
                .isEqualTo(1);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_permission_audit WHERE"
                                        + " action='STAFF_DELETED_CLEANUP' AND operator_id=1001 AND"
                                        + " target_id=2002",
                                Integer.class))
                .isEqualTo(1);
        permissions.deleteRole(operator, "202");
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_role WHERE role_id=202",
                                Integer.class))
                .isZero();
    }

    @Test
    void auditFailureRollsBackTombstoneAndAssignmentDeletionThenRetrySucceeds() {
        db.execute(
                "ALTER TABLE platform_permission_audit ADD CONSTRAINT cleanup_audit_failure CHECK(action <> 'STAFF_DELETED_CLEANUP')");
        try {
            assertThat(post(request(), SECRET).getStatusCode().value()).isEqualTo(503);
            assertThat(count("platform_staff_tombstone")).isZero();
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM platform_staff_role WHERE staff_id=2002",
                                    Integer.class))
                    .isEqualTo(1);
        } finally {
            db.execute("ALTER TABLE platform_permission_audit DROP CHECK cleanup_audit_failure");
        }
        assertThat(post(request(), SECRET).getStatusCode().value()).isEqualTo(200);
        assertThat(count("platform_staff_tombstone")).isEqualTo(1);
    }

    @Test
    void cleanupSerializesWithConcurrentAssignmentAndPreventsReassignment() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var clean =
                    pool.submit(
                            () -> {
                                start.await();
                                cleanup.clean("2002", "1001");
                                return true;
                            });
            var assign =
                    pool.submit(
                            () -> {
                                start.await();
                                try {
                                    permissions.assign(operator, "2002", List.of("202"));
                                } catch (ResponseStatusException failure) {
                                    assertThat(failure.getStatusCode().value()).isEqualTo(409);
                                }
                                return true;
                            });
            start.countDown();
            assertThat(clean.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(assign.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM platform_staff_role WHERE staff_id=2002",
                                    Integer.class))
                    .isZero();
            assertThat(count("platform_staff_tombstone")).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
