package com.nwpu.taobay.rbac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nwpu.taobay.rbac.permission.MerchantIdentity;
import com.nwpu.taobay.rbac.permission.MerchantPermissions;
import com.nwpu.taobay.rbac.permission.PermissionCatalog;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    @Autowired JdbcTemplate db;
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
}
