package com.nwpu.taobay.rbac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.rbac.platform.PlatformAuthentication;
import com.nwpu.taobay.rbac.platform.PlatformIdentity;
import com.nwpu.taobay.rbac.platform.PlatformPermissionCatalog;
import com.nwpu.taobay.rbac.platform.PlatformPermissions;
import com.nwpu.taobay.rbac.platform.PlatformSessionsClient;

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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@ActiveProfiles("rbac-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///rbac_platform_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test",
            "login.service-token=rbac-platform-test-only-secret-00000000000"
        })
class PlatformPermissionsTests {
    @Autowired PlatformPermissions permissions;
    @Autowired PlatformPermissionCatalog catalog;
    @Autowired PlatformAuthentication authentication;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @MockitoBean PlatformSessionsClient sessions;
    final PlatformIdentity operator = new PlatformIdentity("1001", "1");
    final String secret = "rbac-platform-test-only-secret-00000000000";

    @BeforeEach
    void setup() throws Exception {
        for (String table :
                List.of(
                        "platform_staff_role",
                        "platform_staff_tombstone",
                        "platform_role_resource",
                        "platform_role_menu",
                        "platform_role",
                        "platform_resource",
                        "platform_menu",
                        "platform_permission_audit",
                        "platform_permission_lock")) {
            if (table.equals("platform_menu")) db.update("UPDATE platform_menu SET parent_id=NULL");
            db.update("DELETE FROM " + table);
        }
        doAnswer(
                        i -> {
                            Map<?, ?> body = i.getArgument(1);
                            return json.readTree(
                                    "platform-token".equals(body.get("token"))
                                            ? "{\"active\":true,\"identity\":{\"staffId\":\"1001\",\"credentialVersion\":\"1\"}}"
                                            : "{\"active\":false,\"identity\":null}");
                        })
                .when(sessions)
                .inspect(any(), any());
        catalog.createMenu(
                "9001",
                new PlatformPermissions.Menu(
                        "1", null, "catalog", "Catalog", "/catalog", "catalog/index", 1, false, 1));
        int n = 10;
        for (String code :
                List.of(
                        "platform:role:read",
                        "platform:role:create",
                        "platform:role:update",
                        "platform:role:delete",
                        "platform:staff:assign",
                        "product:category:platform-list")) {
            String method =
                    code.endsWith(":read") || code.endsWith("-list")
                            ? "GET"
                            : code.endsWith(":update") || code.endsWith(":assign")
                                    ? "PUT"
                                    : code.endsWith(":delete") ? "DELETE" : "POST";
            String path =
                    code.equals("platform:staff:assign")
                            ? "/internal/platform-staff/roles"
                            : code.startsWith("product:")
                                    ? "/mall4cloud_product/admin/category/platform_categories"
                                    : "/mall4cloud_rbac/role";
            catalog.createResource(
                    "9001",
                    new PlatformPermissions.Resource("" + n++, "1", code, code, path, method));
        }
        catalog.provisionRole(
                "9001",
                "1001",
                new PlatformPermissions.Role(
                        "201",
                        "Operator",
                        "",
                        List.of("1"),
                        List.of("10", "11", "12", "13", "14", "15")));
    }

    @Test
    void exactPlatformPermissionCheckAndRealmIsolation() {
        assertThat(
                        permissions.allowed(
                                operator,
                                "product:category:platform-list",
                                "GET",
                                "/mall4cloud_product/admin/category/platform_categories"))
                .isTrue();
        assertThat(
                        permissions.allowed(
                                operator,
                                "product:category:platform-list",
                                "POST",
                                "/mall4cloud_product/admin/category/platform_categories"))
                .isFalse();
        assertThat(
                        permissions.allowed(
                                new PlatformIdentity("1002", "1"),
                                "platform:role:create",
                                "POST",
                                "/mall4cloud_rbac/role"))
                .isFalse();
        // Existing merchant fixtures may use the same numeric role/staff IDs. A platform
        // grant must still not authorize a platform identity with no platform assignment.
        assertThat(permissions.resources(new PlatformIdentity("1002", "1"))).isEmpty();
        assertThat(authentication.authenticate("Bearer platform-token")).isEqualTo(operator);
        assertThatThrownBy(() -> authentication.authenticate("Bearer merchant-token"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void trustedProvisioningAndOrdinaryRoleMutationAuditAndRevokeImmediately() {
        permissions.saveRole(
                operator,
                new PlatformPermissions.Role("202", "Reader", "", List.of("1"), List.of("15")),
                false);
        permissions.assign(operator, "1002", List.of("202"));
        assertThat(permissions.resources(new PlatformIdentity("1002", "1"))).hasSize(1);
        assertThatThrownBy(() -> permissions.deleteRole(operator, "202"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(409));
        permissions.assign(operator, "1002", List.of());
        assertThat(permissions.resources(new PlatformIdentity("1002", "1"))).isEmpty();
        permissions.saveRole(
                operator,
                new PlatformPermissions.Role("202", "Updated", "", List.of("1"), List.of()),
                true);
        permissions.deleteRole(operator, "202");
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_permission_audit WHERE action IN"
                                    + " ('ROLE_CREATE','ROLE_UPDATE','ROLE_DELETE','STAFF_ROLES_REPLACE')",
                                Integer.class))
                .isEqualTo(5);
    }

    @Test
    void cannotDelegateUnownedPlatformResources() {
        catalog.createResource(
                "9001",
                new PlatformPermissions.Resource(
                        "20", "1", "Hidden", "platform:hidden", "/hidden", "POST"));
        assertThatThrownBy(
                        () ->
                                permissions.saveRole(
                                        operator,
                                        new PlatformPermissions.Role(
                                                "202",
                                                "Escalation",
                                                "",
                                                List.of("1"),
                                                List.of("20")),
                                        false))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                permissions.assign(
                                        new PlatformIdentity("1002", "1"), "1003", List.of("201")))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void auditFailureRollsBackPlatformGrant() {
        db.execute(
                "ALTER TABLE platform_permission_audit ADD CONSTRAINT reject_platform_role"
                        + " CHECK(action <> 'ROLE_CREATE')");
        try {
            assertThatThrownBy(
                            () ->
                                    permissions.saveRole(
                                            operator,
                                            new PlatformPermissions.Role(
                                                    "202", "Rollback", "", List.of(), List.of()),
                                            false))
                    .isInstanceOf(RuntimeException.class);
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM platform_role WHERE role_id=202",
                                    Integer.class))
                    .isZero();
        } finally {
            db.execute("ALTER TABLE platform_permission_audit DROP CHECK reject_platform_role");
        }
    }

    @Test
    void httpCheckRequiresSecretAndLivePlatformSession() throws Exception {
        var body =
                Map.of(
                        "token",
                        "platform-token",
                        "permissionCode",
                        "product:category:platform-list",
                        "httpMethod",
                        "GET",
                        "serverPath",
                        "/mall4cloud_product/admin/category/platform_categories");
        var headers = new HttpHeaders();
        assertThat(
                        http.postForEntity(
                                        "/internal/platform-permissions/check", body, String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(403);
        headers.set("X-Login-Service-Token", secret);
        var result =
                http.exchange(
                        "/internal/platform-permissions/check",
                        HttpMethod.POST,
                        new HttpEntity<>(body, headers),
                        JsonNode.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody().path("allowed").booleanValue()).isTrue();
        assertThat(result.getBody().path("identity").has("shopId")).isFalse();
        doReturn(json.readTree("{\"active\":false,\"identity\":null}"))
                .when(sessions)
                .inspect(any(), any());
        assertThat(
                        http.exchange(
                                        "/internal/platform-permissions/check",
                                        HttpMethod.POST,
                                        new HttpEntity<>(body, headers),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        doThrow(new IllegalStateException("auth unavailable")).when(sessions).inspect(any(), any());
        assertThat(
                        http.exchange(
                                        "/internal/platform-permissions/check",
                                        HttpMethod.POST,
                                        new HttpEntity<>(body, headers),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(503);
    }

    @Test
    void malformedIdentityCannotIntroduceMerchantShopContext() throws Exception {
        for (String identity :
                List.of(
                        "{\"staffId\":1001,\"credentialVersion\":\"1\"}",
                        "{\"staffId\":\"1001\",\"credentialVersion\":\"1\",\"shopId\":\"0\"}")) {
            doReturn(json.readTree("{\"active\":true,\"identity\":" + identity + "}"))
                    .when(sessions)
                    .inspect(any(), any());
            assertThatThrownBy(() -> authentication.authenticate("Bearer platform-token"))
                    .isInstanceOf(ResponseStatusException.class);
        }
    }

    @Test
    void roleReadAndWriteRequireMatchingCurrentManagementPermission() {
        var unprivileged = new PlatformIdentity("1002", "1");
        assertThatThrownBy(() -> permissions.role(unprivileged, "201"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(
                        () ->
                                permissions.saveRole(
                                        unprivileged,
                                        new PlatformPermissions.Role(
                                                "202", "Unauthorized", "", List.of(), List.of()),
                                        false))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
        db.update(
                "UPDATE platform_resource SET http_method='POST' WHERE"
                        + " permission_code='platform:role:read'");
        assertThatThrownBy(() -> permissions.role(operator, "201"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_role WHERE role_id=202",
                                Integer.class))
                .isZero();
    }

    @Test
    void managementOperatorCannotAssignEditDeleteOrStripUnownedRoleGrants() {
        catalog.createResource(
                "9001",
                new PlatformPermissions.Resource(
                        "20", "1", "Hidden", "platform:hidden", "/hidden", "POST"));
        catalog.provisionRole(
                "9001",
                "1002",
                new PlatformPermissions.Role("202", "Privileged", "", List.of("1"), List.of("20")));
        assertThatThrownBy(() -> permissions.assign(operator, "1003", List.of("202")))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(() -> permissions.assign(operator, "1002", List.of()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(
                        () ->
                                permissions.saveRole(
                                        operator,
                                        new PlatformPermissions.Role(
                                                "202", "Stripped", "", List.of(), List.of()),
                                        true))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(() -> permissions.deleteRole(operator, "202"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
        assertThat(
                        db.queryForList(
                                "SELECT resource_id FROM platform_role_resource WHERE role_id=202",
                                String.class))
                .containsExactly("20");
        assertThat(
                        db.queryForList(
                                "SELECT staff_id FROM platform_staff_role WHERE role_id=202",
                                String.class))
                .containsExactly("1002");
    }

    @Test
    void auditFailureRestoresAssignmentAndExistingRoleGrants() {
        permissions.saveRole(
                operator,
                new PlatformPermissions.Role("202", "Reader", "", List.of("1"), List.of("15")),
                false);
        permissions.assign(operator, "1002", List.of("202"));
        db.update("DELETE FROM platform_permission_audit");
        db.execute(
                "ALTER TABLE platform_permission_audit ADD CONSTRAINT reject_platform_mutation"
                    + " CHECK(action NOT IN ('STAFF_ROLES_REPLACE','ROLE_UPDATE','ROLE_DELETE'))");
        try {
            assertThatThrownBy(() -> permissions.assign(operator, "1002", List.of()))
                    .isInstanceOf(RuntimeException.class);
            assertThat(permissions.resources(new PlatformIdentity("1002", "1")))
                    .extracting(PlatformPermissions.Resource::resourceId)
                    .containsExactly("15");
            assertThatThrownBy(
                            () ->
                                    permissions.saveRole(
                                            operator,
                                            new PlatformPermissions.Role(
                                                    "202", "Changed", "", List.of(), List.of()),
                                            true))
                    .isInstanceOf(RuntimeException.class);
            assertThat(permissions.role(operator, "202").name()).isEqualTo("Reader");
            assertThat(permissions.role(operator, "202").resourceIds()).containsExactly("15");
        } finally {
            db.execute("ALTER TABLE platform_permission_audit DROP CHECK reject_platform_mutation");
        }
    }

    @Test
    void rejectsSelfParentWithoutAuditAndRetainsValidMenuHierarchy() {
        int audits =
                db.queryForObject("SELECT COUNT(*) FROM platform_permission_audit", Integer.class);
        assertThatThrownBy(
                        () ->
                                catalog.createMenu(
                                        "9001",
                                        new PlatformPermissions.Menu(
                                                "2",
                                                "2",
                                                "self",
                                                "Self",
                                                "/self",
                                                "self/index",
                                                1,
                                                false,
                                                1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_menu WHERE menu_id=2",
                                Integer.class))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_permission_audit", Integer.class))
                .isEqualTo(audits);
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "INSERT INTO platform_menu VALUES"
                                            + " (2,2,'self','Self','/self','self/index',1,FALSE,1)"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        catalog.createMenu(
                "9001",
                new PlatformPermissions.Menu(
                        "2", "1", "child", "Child", "/child", "child/index", 1, false, 2));
        catalog.provisionRole(
                "9001",
                "1002",
                new PlatformPermissions.Role("202", "Child reader", "", List.of("2"), List.of()));
        assertThat(permissions.menus(new PlatformIdentity("1002", "1")))
                .extracting(PlatformPermissions.Menu::menuId)
                .containsExactly("1", "2");
        assertThat(permissions.menus(new PlatformIdentity("1002", "1")).get(1).parentId())
                .isEqualTo("1");
    }

    @Test
    void roleAuditRecordsNormalizedPersistedGrants() throws Exception {
        var duplicate =
                new PlatformPermissions.Role(
                        "202", "Duplicate", "", List.of("1", "1"), List.of("15", "15"));
        permissions.saveRole(operator, duplicate, false);
        JsonNode created =
                json.readTree(
                        db.queryForObject(
                                "SELECT detail FROM platform_permission_audit WHERE"
                                        + " action='ROLE_CREATE' AND target_id=202",
                                String.class));
        assertThat(created.path("menuIds").size()).isEqualTo(1);
        assertThat(created.path("resourceIds").size()).isEqualTo(1);
        permissions.saveRole(operator, duplicate, true);
        JsonNode updated =
                json.readTree(
                        db.queryForObject(
                                "SELECT detail FROM platform_permission_audit WHERE"
                                        + " action='ROLE_UPDATE' AND target_id=202",
                                String.class));
        assertThat(updated.path("resourceIds").size()).isEqualTo(1);
        catalog.provisionRole(
                "9001",
                "1003",
                new PlatformPermissions.Role(
                        "203", "Provision duplicate", "", List.of("1", "1"), List.of("15", "15")));
        JsonNode provisioned =
                json.readTree(
                        db.queryForObject(
                                "SELECT detail FROM platform_permission_audit WHERE"
                                        + " action='ROLE_PROVISION' AND target_id=203",
                                String.class));
        assertThat(provisioned.at("/role/menuIds").size()).isEqualTo(1);
        assertThat(provisioned.at("/role/resourceIds").size()).isEqualTo(1);
    }

    @Test
    void batchedAssignmentReadsActorPermissionsOnceAndChecksBothOldAndNewGrants() {
        var roles = new java.util.ArrayList<String>();
        for (int n = 202; n < 222; n++) {
            String id = "" + n;
            roles.add(id);
            permissions.saveRole(
                    operator,
                    new PlatformPermissions.Role(
                            id, "Batch " + id, "", List.of("1"), List.of("15")),
                    false);
        }
        org.mockito.Mockito.clearInvocations(db);
        permissions.assign(operator, "1002", roles);
        var batchQueries =
                org.mockito.Mockito.mockingDetails(db).getInvocations().stream()
                        .filter(
                                i ->
                                        i.getMethod().getName().equals("query")
                                                && i.getArguments().length > 0
                                                && i.getArgument(0)
                                                        instanceof
                                                        org.springframework.jdbc.core.SqlProvider)
                        .map(
                                i ->
                                        ((org.springframework.jdbc.core.SqlProvider)
                                                        i.getArgument(0))
                                                .getSql())
                        .distinct()
                        .filter(sql -> sql.contains("role_id IN ("))
                        .toList();
        assertThat(batchQueries).hasSize(3);
        var actorReads =
                org.mockito.Mockito.mockingDetails(db).getInvocations().stream()
                        .filter(
                                i ->
                                        i.getMethod().getName().equals("query")
                                                && i.getMethod().getParameterTypes().length == 3
                                                && i.getMethod().getParameterTypes()[1]
                                                        == org.springframework.jdbc.core.RowMapper
                                                                .class)
                        .map(i -> (String) i.getArgument(0))
                        .filter(
                                sql ->
                                        sql.contains("SELECT DISTINCT r.*")
                                                || sql.contains("WITH RECURSIVE visible"))
                        .toList();
        assertThat(actorReads).hasSize(2);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_staff_role WHERE staff_id=1002",
                                Integer.class))
                .isEqualTo(20);
        permissions.assign(operator, "1002", List.of());
        assertThat(permissions.resources(new PlatformIdentity("1002", "1"))).isEmpty();
    }

    @Test
    void tombstonesRejectAssignmentAndTrustedProvisioningWithoutNewAudit() {
        db.update("INSERT INTO platform_staff_tombstone(staff_id) VALUES (?)", "1002");
        int auditCount =
                db.queryForObject("SELECT COUNT(*) FROM platform_permission_audit", Integer.class);
        assertThatThrownBy(() -> permissions.assign(operator, "1002", List.of("201")))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(
                        () ->
                                catalog.provisionRole(
                                        "9001",
                                        "1002",
                                        new PlatformPermissions.Role(
                                                "202", "Removed", "", List.of("1"), List.of("15"))))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_staff_role WHERE staff_id=1002",
                                Integer.class))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_role WHERE role_id=202",
                                Integer.class))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_permission_audit", Integer.class))
                .isEqualTo(auditCount);
    }
}
