package com.nwpu.taobay.rbac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nwpu.taobay.rbac.permission.MerchantIdentity;
import com.nwpu.taobay.rbac.permission.MerchantPermissions;
import com.nwpu.taobay.rbac.permission.PermissionCatalog;
import com.nwpu.taobay.rbac.permission.ShopPermissionLock;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlProvider;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@ActiveProfiles("rbac-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///rbac_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test",
            "login.service-token=rbac-test-only-service-secret-000000000000"
        })
class MerchantPermissionsTests {
    static com.sun.net.httpserver.HttpServer fixture;
    static volatile String leafResponse = "9007199254740994";

    static {
        try {
            fixture =
                    com.sun.net.httpserver.HttpServer.create(
                            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            fixture.createContext(
                    "/internal/merchant-sessions/introspect",
                    exchange -> {
                        String request =
                                new String(
                                        exchange.getRequestBody().readAllBytes(),
                                        java.nio.charset.StandardCharsets.UTF_8);
                        String body =
                                request.contains("merchant-test-token")
                                        ? "{\"active\":true,\"identity\":{\"staffId\":\"1001\",\"shopId\":\"101\",\"credentialVersion\":\"1\"}}"
                                        : "{\"active\":false,\"identity\":null}";
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(200, bytes.length);
                        exchange.getResponseBody().write(bytes);
                        exchange.close();
                    });
            fixture.createContext(
                    "/api/segment/get/rbac_role",
                    exchange -> {
                        byte[] bytes =
                                leafResponse.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(200, bytes.length);
                        exchange.getResponseBody().write(bytes);
                        exchange.close();
                    });
            fixture.start();
        } catch (java.io.IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @org.springframework.test.context.DynamicPropertySource
    static void properties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("login.auth-url", () -> "http://127.0.0.1:" + fixture.getAddress().getPort());
        registry.add("rbac.leaf-url", () -> "http://127.0.0.1:" + fixture.getAddress().getPort());
    }

    @AfterAll
    static void stopFixture() {
        fixture.stop(0);
    }

    @Autowired MerchantPermissions permissions;
    @Autowired PermissionCatalog catalog;
    @MockitoSpyBean JdbcTemplate db;
    @Autowired ShopPermissionLock shopLock;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired TestRestTemplate http;
    final MerchantIdentity owner = new MerchantIdentity("1001", "101", "1");
    final MerchantIdentity foreign = new MerchantIdentity("1001", "102", "1");

    @BeforeEach
    void setup() {
        for (String table :
                List.of(
                        "merchant_staff_role",
                        "merchant_role_resource",
                        "merchant_role_menu",
                        "merchant_role",
                        "merchant_resource",
                        "merchant_menu",
                        "merchant_permission_audit",
                        "merchant_permission_lock")) db.update("DELETE FROM " + table);
        catalog.createMenu(
                "9001",
                new MerchantPermissions.Menu(
                        "1",
                        null,
                        "products",
                        "Products",
                        "/products",
                        "products/index",
                        1,
                        false,
                        0));
        int n = 10;
        for (String code :
                List.of(
                        "rbac:role:read",
                        "rbac:role:create",
                        "rbac:role:update",
                        "rbac:role:delete",
                        "rbac:staff:assign",
                        "product:create")) {
            catalog.createResource(
                    "9001",
                    new MerchantPermissions.Resource(
                            "" + n++,
                            "1",
                            code,
                            code,
                            code.equals("product:create")
                                    ? "/products"
                                    : code.equals("rbac:staff:assign")
                                            ? "/internal/merchant-staff/roles"
                                            : "/mall4cloud_rbac/role",
                            code.endsWith(":read")
                                    ? "GET"
                                    : code.endsWith(":update") || code.endsWith(":assign")
                                            ? "PUT"
                                            : code.endsWith(":delete") ? "DELETE" : "POST"));
        }
        catalog.provisionRole(
                "9001",
                "101",
                "1001",
                new MerchantPermissions.RoleInput(
                        "201",
                        "Owner",
                        "",
                        List.of("1"),
                        List.of("10", "11", "12", "13", "14", "15")));
    }

    @Test
    void permissionsAreTenantScopedAndMatchMethodPathExactly() {
        assertThat(permissions.allowed(owner, "product:create", "POST", "/products")).isTrue();
        assertThat(permissions.allowed(owner, "product:create", "DELETE", "/products")).isFalse();
        assertThat(permissions.allowed(owner, "product:create", "POST", "/other")).isFalse();
        assertThat(permissions.resources(foreign)).isEmpty();
        assertThat(permissions.menus(foreign)).isEmpty();
    }

    @Test
    void auditedRoleLifecycleAndAssignmentRevocationAreImmediate() {
        var role =
                new MerchantPermissions.RoleInput(
                        "202", "Seller", "remark", List.of("1"), List.of("15"));
        permissions.saveRole(owner, role, false);
        permissions.assign(owner, "1002", List.of("202"));
        var seller = new MerchantIdentity("1002", "101", "1");
        assertThat(permissions.allowed(seller, "product:create", "POST", "/products")).isTrue();
        assertThatThrownBy(() -> permissions.deleteRole(owner, "202"))
                .isInstanceOf(ResponseStatusException.class);
        permissions.assign(owner, "1002", List.of());
        assertThat(permissions.resources(seller)).isEmpty();
        permissions.saveRole(
                owner,
                new MerchantPermissions.RoleInput(
                        "202", "Seller2", "updated", List.of("1"), List.of()),
                true);
        permissions.deleteRole(owner, "202");
        assertThat(permissions.roles(owner))
                .extracting(MerchantPermissions.Role::roleId)
                .containsExactly("201");
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM merchant_permission_audit WHERE shop_id=101"
                                    + " AND action IN"
                                    + " ('ROLE_CREATE','ROLE_UPDATE','ROLE_DELETE','STAFF_ROLES_REPLACE')",
                                Integer.class))
                .isEqualTo(5);
    }

    @Test
    void cannotGrantUnownedResourcesOrModifyForeignRole() {
        catalog.createMenu(
                "9001",
                new MerchantPermissions.Menu(
                        "2", null, "admin", "Admin", "/admin", "admin/index", 1, false, 0));
        catalog.createResource(
                "9001",
                new MerchantPermissions.Resource(
                        "20", "2", "Hidden", "admin:only", "/admin", "POST"));
        assertThatThrownBy(
                        () ->
                                permissions.saveRole(
                                        owner,
                                        new MerchantPermissions.RoleInput(
                                                "202",
                                                "Escalation",
                                                "",
                                                List.of("2"),
                                                List.of("20")),
                                        false))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM merchant_role WHERE role_id=202",
                                Integer.class))
                .isZero();
        catalog.provisionRole(
                "9001",
                "102",
                "2002",
                new MerchantPermissions.RoleInput(
                        "203", "Foreign", "", List.of("1"), List.of("15")));
        assertThatThrownBy(
                        () ->
                                permissions.saveRole(
                                        owner,
                                        new MerchantPermissions.RoleInput(
                                                "203", "Changed", "", List.of("1"), List.of("15")),
                                        true))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> permissions.assign(owner, "1002", List.of("203")))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void missingPermissionDeniesWritesAndDoesNotAuditSuccess() {
        int before =
                db.queryForObject("SELECT COUNT(*) FROM merchant_permission_audit", Integer.class);
        assertThatThrownBy(
                        () ->
                                permissions.saveRole(
                                        new MerchantIdentity("1002", "101", "1"),
                                        new MerchantPermissions.RoleInput(
                                                "202", "No", "", List.of(), List.of()),
                                        false))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM merchant_permission_audit", Integer.class))
                .isEqualTo(before);
    }

    @Test
    void auditFailureRollsBackBusinessMutation() {
        db.execute(
                "ALTER TABLE merchant_permission_audit ADD CONSTRAINT reject_rbac_audit"
                        + " CHECK(action <> 'ROLE_CREATE')");
        try {
            assertThatThrownBy(
                            () ->
                                    permissions.saveRole(
                                            owner,
                                            new MerchantPermissions.RoleInput(
                                                    "202",
                                                    "Rollback",
                                                    "",
                                                    List.of("1"),
                                                    List.of("15")),
                                            false))
                    .isInstanceOf(RuntimeException.class);
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM merchant_role WHERE role_id=202",
                                    Integer.class))
                    .isZero();
        } finally {
            db.execute("ALTER TABLE merchant_permission_audit DROP CHECK reject_rbac_audit");
        }
    }

    @Test
    void unknownOrUnauthenticatedHttpWritesCannotBootstrap() {
        assertThat(
                        http.getForEntity("/mall4cloud_rbac/menu/route", String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        assertThat(
                        http.exchange(
                                        "/mall4cloud_rbac/role",
                                        HttpMethod.PUT,
                                        new HttpEntity<>(Map.of("roleId", "202")),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        assertThat(
                        http.postForEntity(
                                        "/internal/merchant-permissions/check",
                                        Map.of("token", "x"),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(403);
        assertThat(
                        http.postForEntity("/internal/bootstrap", Map.of(), String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(403);
    }

    @Test
    void longIdsRemainStringsAndDuplicateNamesConflict() {
        permissions.saveRole(
                owner,
                new MerchantPermissions.RoleInput(
                        "9007199254740993", "Large", "", List.of(), List.of()),
                false);
        assertThat(permissions.roles(owner))
                .extracting(MerchantPermissions.Role::roleId)
                .contains("9007199254740993");
        assertThatThrownBy(
                        () ->
                                permissions.saveRole(
                                        owner,
                                        new MerchantPermissions.RoleInput(
                                                "202", "Large", "", List.of(), List.of()),
                                        false))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void publicCreateUsesLeafAndFailureDoesNotWrite() {
        var headers = new HttpHeaders();
        headers.setBearerAuth("merchant-test-token");
        var input =
                Map.of("name", "Leaf role", "menuIds", List.of("1"), "resourceIds", List.of("15"));
        leafResponse = "9007199254740994";
        var result =
                http.exchange(
                        "/mall4cloud_rbac/role",
                        HttpMethod.POST,
                        new HttpEntity<>(input, headers),
                        String.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).contains("\"roleId\":\"9007199254740994\"");
        assertThat(permissions.roles(owner))
                .extracting(MerchantPermissions.Role::roleId)
                .contains("9007199254740994");
        leafResponse = "not-an-id";
        result =
                http.exchange(
                        "/mall4cloud_rbac/role",
                        HttpMethod.POST,
                        new HttpEntity<>(input, headers),
                        String.class);
        assertThat(result.getStatusCode().value()).isEqualTo(503);
        assertThat(permissions.roles(owner)).hasSize(2);
        var injection = new HashMap<String, Object>(input);
        injection.put("roleId", "42");
        assertThat(
                        http.exchange(
                                        "/mall4cloud_rbac/role",
                                        HttpMethod.POST,
                                        new HttpEntity<>(injection, headers),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
    }

    @Test
    void currentPermissionsAndInternalCheckAuthenticateMerchantSession() {
        var headers = new HttpHeaders();
        headers.setBearerAuth("merchant-test-token");
        assertThat(
                        http.exchange(
                                        "/mall4cloud_rbac/menu_permission/list",
                                        HttpMethod.GET,
                                        new HttpEntity<>(headers),
                                        String.class)
                                .getBody())
                .contains("product:create");
        headers.set("X-Login-Service-Token", "rbac-test-only-service-secret-000000000000");
        var request =
                Map.of(
                        "token",
                        "merchant-test-token",
                        "permissionCode",
                        "product:create",
                        "httpMethod",
                        "POST",
                        "serverPath",
                        "/products");
        assertThat(
                        http.exchange(
                                        "/internal/merchant-permissions/check",
                                        HttpMethod.POST,
                                        new HttpEntity<>(request, headers),
                                        String.class)
                                .getBody())
                .contains("\"allowed\":true");
        headers.setBearerAuth("member-token");
        assertThat(
                        http.exchange(
                                        "/mall4cloud_rbac/menu/route",
                                        HttpMethod.GET,
                                        new HttpEntity<>(headers),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
    }

    @Test
    void paginationDefaultsBoundariesAndTenantIsolation() {
        var headers = new HttpHeaders();
        headers.setBearerAuth("merchant-test-token");
        var result =
                http.exchange(
                        "/mall4cloud_rbac/role/page",
                        HttpMethod.GET,
                        new HttpEntity<>(headers),
                        String.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).contains("\"total\":1", "\"page\":1", "\"size\":10");
        assertThat(
                        http.exchange(
                                        "/mall4cloud_rbac/role/page?page=99&size=1",
                                        HttpMethod.GET,
                                        new HttpEntity<>(headers),
                                        String.class)
                                .getBody())
                .contains("\"records\":[]");
        assertThat(
                        http.exchange(
                                        "/mall4cloud_rbac/role/page?page=0",
                                        HttpMethod.GET,
                                        new HttpEntity<>(headers),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        catalog.provisionRole(
                "9001",
                "102",
                "2002",
                new MerchantPermissions.RoleInput(
                        "203", "Foreign", "", List.of("1"), List.of("10")));
        result =
                http.exchange(
                        "/mall4cloud_rbac/role/page",
                        HttpMethod.GET,
                        new HttpEntity<>(headers),
                        String.class);
        assertThat(result.getBody()).contains("\"total\":1").doesNotContain("Foreign");
    }

    @Test
    void wrongResourceBindingDoesNotAuthorizeRoleManagement() {
        db.update(
                "UPDATE merchant_resource SET server_path='/wrong' WHERE"
                        + " permission_code='rbac:role:create'");
        assertThatThrownBy(
                        () ->
                                permissions.saveRole(
                                        owner,
                                        new MerchantPermissions.RoleInput(
                                                "202", "Denied", "", List.of(), List.of()),
                                        false))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    @org.junit.jupiter.api.Timeout(30)
    void queuedShopWritesAcquireExclusiveLocksWithoutUpgradeDeadlock() throws Exception {
        var pool = Executors.newFixedThreadPool(5);
        try {
            for (int round = 0; round < 3; round++) {
                var locked = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                var attempts = new CountDownLatch(4);
                var blocker =
                        pool.submit(
                                () ->
                                        new TransactionTemplate(transactionManager)
                                                .executeWithoutResult(
                                                        status -> {
                                                            shopLock.acquire("101");
                                                            locked.countDown();
                                                            await(release);
                                                        }));
                try {
                    assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
                    // Observe actual JDBC attempts while an exclusive lock is held, so the
                    // writers queue together rather than accidentally running sequentially.
                    org.mockito.Mockito.doAnswer(
                                    invocation -> {
                                        attempts.countDown();
                                        return invocation.callRealMethod();
                                    })
                            .when(db)
                            .update(
                                    org.mockito.ArgumentMatchers.startsWith(
                                            "INSERT INTO merchant_permission_lock"),
                                    org.mockito.ArgumentMatchers.any(Object[].class));
                    var writes = new ArrayList<java.util.concurrent.Future<?>>();
                    for (int writer = 0; writer < 4; writer++) {
                        String id = Integer.toString(300 + round * 4 + writer);
                        writes.add(
                                pool.submit(
                                        () ->
                                                permissions.saveRole(
                                                        owner,
                                                        new MerchantPermissions.RoleInput(
                                                                id,
                                                                "Concurrent " + id,
                                                                "",
                                                                List.of("1"),
                                                                List.of("15")),
                                                        false)));
                    }
                    assertThat(attempts.await(5, TimeUnit.SECONDS)).isTrue();
                    for (var write : writes)
                        assertThatThrownBy(() -> write.get(100, TimeUnit.MILLISECONDS))
                                .isInstanceOf(TimeoutException.class);
                    release.countDown();
                    blocker.get(5, TimeUnit.SECONDS);
                    for (var write : writes) write.get(5, TimeUnit.SECONDS);
                } finally {
                    release.countDown();
                }
            }
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM merchant_role WHERE shop_id=101",
                                    Integer.class))
                    .isEqualTo(13);
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM merchant_permission_audit WHERE"
                                        + " action='ROLE_CREATE'",
                                    Integer.class))
                    .isEqualTo(12);
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(20)
    void firstStaffProvisionAndAssignmentSerializeWithAccurateAudit() throws Exception {
        var provisioned = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var assignmentAttempt = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var provision =
                    pool.submit(
                            () ->
                                    new TransactionTemplate(transactionManager)
                                            .executeWithoutResult(
                                                    status -> {
                                                        catalog.provisionRole(
                                                                "9001",
                                                                "101",
                                                                "1002",
                                                                new MerchantPermissions.RoleInput(
                                                                        "202",
                                                                        "First staff role",
                                                                        "",
                                                                        List.of("1"),
                                                                        List.of("15")));
                                                        provisioned.countDown();
                                                        await(release);
                                                    }));
            assertThat(provisioned.await(5, TimeUnit.SECONDS)).isTrue();
            org.mockito.Mockito.doAnswer(
                            invocation -> {
                                assignmentAttempt.countDown();
                                return invocation.callRealMethod();
                            })
                    .when(db)
                    .update(
                            org.mockito.ArgumentMatchers.startsWith(
                                    "INSERT INTO merchant_permission_lock"),
                            org.mockito.ArgumentMatchers.any(Object[].class));
            var assignment = pool.submit(() -> permissions.assign(owner, "1002", List.of()));
            assertThat(assignmentAttempt.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> assignment.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            release.countDown();
            provision.get(5, TimeUnit.SECONDS);
            assignment.get(5, TimeUnit.SECONDS);
            assertThat(permissions.resources(new MerchantIdentity("1002", "101", "1"))).isEmpty();
            String detail =
                    db.queryForObject(
                            "SELECT detail FROM merchant_permission_audit WHERE"
                                + " action='STAFF_ROLES_REPLACE' AND target_id=1002",
                            String.class);
            assertThat(
                            new com.fasterxml.jackson.databind.ObjectMapper()
                                    .readTree(detail)
                                    .path("before")
                                    .get(0)
                                    .textValue())
                    .isEqualTo("202");
            assertThat(
                            db.queryForList(
                                    "SELECT action FROM merchant_permission_audit WHERE"
                                        + " target_id=202 OR (action='STAFF_ROLES_REPLACE' AND"
                                        + " target_id=1002) ORDER BY audit_id",
                                    String.class))
                    .containsExactly("ROLE_PROVISION", "STAFF_ROLES_REPLACE");
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS))
                throw new AssertionError("Timed out waiting for transaction release");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void pageAndSingleRoleReadOnlySelectedRowsAndBatchTheirAssociations() {
        for (int n = 202; n <= 208; n++)
            permissions.saveRole(
                    owner,
                    new MerchantPermissions.RoleInput(
                            "" + n,
                            "Role " + n,
                            "",
                            List.of("1"),
                            n % 2 == 0 ? List.of("15") : List.of()),
                    false);
        catalog.provisionRole(
                "9001",
                "102",
                "2002",
                new MerchantPermissions.RoleInput(
                        "209", "Foreign", "", List.of("1"), List.of("15")));
        var returnedRows = new ArrayList<Integer>();
        var selectedSql = new ArrayList<String>();
        org.mockito.Mockito.doAnswer(
                        invocation -> {
                            List<?> rows = (List<?>) invocation.callRealMethod();
                            returnedRows.add(rows.size());
                            selectedSql.add(invocation.getArgument(0));
                            return rows;
                        })
                .when(db)
                .query(
                        org.mockito.ArgumentMatchers.contains("SELECT * FROM merchant_role WHERE"),
                        org.mockito.ArgumentMatchers.<RowMapper<Object>>any(),
                        org.mockito.ArgumentMatchers.any(Object[].class));
        org.mockito.Mockito.clearInvocations(db);
        var page = permissions.rolePage(owner, 2, 2);
        assertThat(page.total()).isEqualTo(8);
        assertThat(page.records())
                .extracting(MerchantPermissions.Role::roleId)
                .containsExactly("203", "204");
        assertThat(page.records().get(0).resourceIds()).isEmpty();
        assertThat(page.records().get(1).resourceIds()).containsExactly("15");
        assertThat(returnedRows).containsExactly(2);
        assertThat(selectedSql.get(0)).contains("WHERE shop_id=?", "LIMIT ? OFFSET ?");
        assertBatchGrantQueries(2);

        returnedRows.clear();
        selectedSql.clear();
        org.mockito.Mockito.clearInvocations(db);
        assertThat(permissions.role(owner, "206").resourceIds()).containsExactly("15");
        assertThat(returnedRows).containsExactly(1);
        assertThat(selectedSql.get(0)).contains("WHERE shop_id=? AND role_id=?");
        assertBatchGrantQueries(1);

        returnedRows.clear();
        org.mockito.Mockito.clearInvocations(db);
        assertThatThrownBy(() -> permissions.role(owner, "209"))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(returnedRows).containsExactly(0);
        assertThat(grantQueries()).isEmpty();

        returnedRows.clear();
        org.mockito.Mockito.clearInvocations(db);
        assertThat(permissions.roles(owner)).hasSize(8);
        assertThat(returnedRows).containsExactly(8);
        assertBatchGrantQueries(8);

        returnedRows.clear();
        org.mockito.Mockito.clearInvocations(db);
        assertThat(permissions.rolePage(owner, Integer.MAX_VALUE, 100).records()).isEmpty();
        assertThat(returnedRows).containsExactly(0);
        assertThat(grantQueries()).isEmpty();
    }

    private List<String> grantQueries() {
        return org.mockito.Mockito.mockingDetails(db).getInvocations().stream()
                .filter(
                        i ->
                                i.getMethod().getName().equals("query")
                                        && i.getArguments().length == 2
                                        && i.getArgument(0) instanceof SqlProvider
                                        && i.getArgument(1) instanceof RowCallbackHandler)
                .map(i -> ((SqlProvider) i.getArgument(0)).getSql())
                .toList();
    }

    private void assertBatchGrantQueries(int selectedCount) {
        assertThat(grantQueries())
                .hasSize(2)
                .allSatisfy(
                        sql -> {
                            assertThat(sql).contains("WHERE shop_id=? AND role_id IN (");
                            assertThat(
                                            sql.substring(
                                                            sql.indexOf(" IN (") + 5,
                                                            sql.indexOf(") ORDER BY"))
                                                    .chars()
                                                    .filter(c -> c == '?')
                                                    .count())
                                    .isEqualTo(selectedCount);
                        });
    }
}
