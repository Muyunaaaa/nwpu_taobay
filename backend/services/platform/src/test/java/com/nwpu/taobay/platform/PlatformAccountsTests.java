package com.nwpu.taobay.platform;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.platform.account.PlatformAccounts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

@ActiveProfiles("platform-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "login.service-token=platform-credential-test-secret-at-least-32",
            "platform.staff-cleanup-scheduling-enabled=false",
            "spring.datasource.url=jdbc:tc:mysql:8.4:///platform_test?useAffectedRows=true",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class PlatformAccountsTests {
    private static final long STAFF = 9007199254740993L;
    private static final String VERIFY = "/internal/platform-accounts/verify";
    private static final String INSPECT = "/internal/platform-accounts/inspect";
    @Autowired PlatformAccounts accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestRestTemplate http;

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM platform_staff");
        jdbc.update("DELETE FROM platform_staff_audit");
        jdbc.update("DELETE FROM platform_staff_cleanup_outbox");
    }

    private void staff(long id, String number) {
        accounts.createStaff(1, id, "平台员工", "/avatar", number, null);
    }

    private HttpHeaders headers() {
        var h = new HttpHeaders();
        h.set("X-Login-Service-Token", "platform-credential-test-secret-at-least-32");
        return h;
    }

    private void account() {
        staff(STAFF, null);
        accounts.createAccount(1, STAFF, "platform_1", "123456", 1);
    }

    @Test
    void separatesProfilesAndAccountsAndSupportsPlatformPasswordRules() {
        staff(STAFF, null);
        assertThat(accounts.verifyPassword("platform_1", "123456")).isEmpty();
        accounts.createAccount(1, STAFF, "platform_1", "123456", 1);
        assertThat(accounts.verifyPassword("platform_1", "123456").orElseThrow().staffId())
                .isEqualTo("9007199254740993");
        assertThat(accounts.verifyPassword("PLATFORM_1", "123456")).isEmpty();
        assertThat(accounts.verifyPassword("missing_1", "123456")).isEmpty();
        assertThat(accounts.verifyPassword("platform_1", "wrong!")).isEmpty();
        accounts.updateAccount(1, STAFF, "platform_1", "😀! 密码🌟", 1);
        assertThat(accounts.verifyPassword("platform_1", "😀! 密码🌟")).isPresent();
        accounts.updateAccount(1, STAFF, "platform_1", "😀".repeat(16), 1);
        assertThat(accounts.verifyPassword("platform_1", "😀".repeat(16))).isPresent();
        assertThatThrownBy(() -> accounts.updateAccount(1, STAFF, "platform_1", "😀".repeat(17), 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void accountSavesInvalidateOldVersionsIncludingUnchangedSavesAndDeletion() {
        account();
        assertThat(accounts.activeIdentity(STAFF, 1)).isPresent();
        accounts.updateAccount(1, STAFF, "platform_1", null, 1);
        assertThat(accounts.activeIdentity(STAFF, 1)).isEmpty();
        assertThat(accounts.activeIdentity(STAFF, 2)).isPresent();
        accounts.updateAccount(1, STAFF, "platform_1", null, 0);
        assertThat(accounts.verifyPassword("platform_1", "123456")).isEmpty();
        accounts.updateAccount(1, STAFF, "platform_1", null, 1);
        assertThat(accounts.activeIdentity(STAFF, 4)).isPresent();
        accounts.deleteStaff(1, STAFF);
        assertThat(accounts.activeIdentity(STAFF, 4)).isEmpty();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM platform_staff_account", Integer.class))
                .isZero();
    }

    @Test
    void optionalContactFieldsDoNotUseMerchantRulesAndEmployeeNumbersAreUniqueWhenPresent() {
        accounts.createStaff(1, STAFF, "名".repeat(5000), "/avatar", null, "+44 20 1234");
        staff(STAFF + 1, "");
        staff(STAFF + 2, "P01");
        assertThatThrownBy(() -> staff(STAFF + 3, "P01")).isInstanceOf(DuplicateKeyException.class);
        staff(STAFF + 3, "p01");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM platform_staff", Integer.class))
                .isEqualTo(4);
    }

    @Test
    void protectsUsernameUniquenessAndDoesNotPersistPasswordsInAudits() {
        account();
        staff(STAFF + 1, null);
        assertThatThrownBy(() -> accounts.createAccount(1, STAFF + 1, "platform_1", "123456", 1))
                .isInstanceOf(DuplicateKeyException.class);
        accounts.createAccount(1, STAFF + 1, "platform_2", "123456", 1);
        var hashes =
                jdbc.queryForList("SELECT password_hash FROM platform_staff_account", String.class);
        assertThat(hashes)
                .hasSize(2)
                .doesNotHaveDuplicates()
                .allMatch(h -> h.startsWith("$2a$12$"));
        assertThat(jdbc.queryForList("SELECT content FROM platform_staff_audit", String.class))
                .noneMatch(s -> s.contains("123456") || hashes.stream().anyMatch(s::contains));
    }

    @Test
    void auditFailureRollsBackAccountMutation() {
        staff(STAFF, null);
        jdbc.execute("ALTER TABLE platform_staff_audit RENAME TO platform_staff_audit_offline");
        try {
            assertThatThrownBy(() -> accounts.createAccount(1, STAFF, "platform_1", "123456", 1))
                    .isInstanceOf(DataAccessException.class);
            assertThat(accounts.verifyPassword("platform_1", "123456")).isEmpty();
        } finally {
            jdbc.execute("ALTER TABLE platform_staff_audit_offline RENAME TO platform_staff_audit");
        }
    }

    @Test
    void requiresSecretAndReturnsOnlyServerOwnedStringIdentity() {
        account();
        var credentials =
                Map.of(
                        "username",
                        "platform_1",
                        "password",
                        "123456",
                        "staffId",
                        "42",
                        "shopId",
                        "1");
        assertThat(http.postForEntity(VERIFY, credentials, String.class).getStatusCode().value())
                .isEqualTo(403);
        var result =
                http.postForEntity(
                        VERIFY, new HttpEntity<>(credentials, headers()), JsonNode.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getBody().at("/identity/staffId").textValue())
                .isEqualTo(Long.toString(STAFF));
        assertThat(result.getBody().at("/identity/credentialVersion").textValue()).isEqualTo("1");
        assertThat(result.getBody().toString())
                .doesNotContain("password", "hash", "123456", "shopId");
    }

    @Test
    void inspectionRejectsNonCanonicalOrNonStringIdsAndRecognizesRevocation() {
        account();
        var body = Map.of("staffId", Long.toString(STAFF), "credentialVersion", "1");
        assertThat(http.postForEntity(INSPECT, body, String.class).getStatusCode().value())
                .isEqualTo(403);
        assertThat(
                        http.postForEntity(
                                        INSPECT, new HttpEntity<>(body, headers()), JsonNode.class)
                                .getBody()
                                .path("active")
                                .booleanValue())
                .isTrue();
        for (Object id :
                new Object[] {STAFF, "01", "+1", "0", "-1", "9223372036854775808", "1.0"}) {
            assertThat(
                            http.postForEntity(
                                            INSPECT,
                                            new HttpEntity<>(
                                                    Map.of("staffId", id, "credentialVersion", "1"),
                                                    headers()),
                                            String.class)
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        }
        accounts.updateAccount(1, STAFF, "platform_1", null, 0);
        assertThat(
                        http.postForEntity(
                                        INSPECT, new HttpEntity<>(body, headers()), JsonNode.class)
                                .getBody()
                                .path("active")
                                .booleanValue())
                .isFalse();
    }

    @Test
    void rejectsMalformedCredentialsAndFailsClosedOnDatabaseFailure() {
        for (var input :
                java.util.List.of(
                        Map.of("username", "1234", "password", "123456"),
                        Map.of("username", "platform_1", "password", "12345"),
                        Map.of("username", "platform_1", "password", true))) {
            assertThat(
                            http.postForEntity(
                                            VERIFY,
                                            new HttpEntity<>(input, headers()),
                                            String.class)
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        }
        jdbc.execute("ALTER TABLE platform_staff_account RENAME TO platform_staff_account_offline");
        try {
            assertThat(
                            http.postForEntity(
                                            VERIFY,
                                            new HttpEntity<>(
                                                    Map.of(
                                                            "username",
                                                            "platform_1",
                                                            "password",
                                                            "123456"),
                                                    headers()),
                                            String.class)
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(503);
        } finally {
            jdbc.execute(
                    "ALTER TABLE platform_staff_account_offline RENAME TO platform_staff_account");
        }
    }

    @Test
    void publicManagementRoutesRemainClosedEvenWithForgedPlatformIdentity() {
        var h = headers();
        h.setBearerAuth("forged-platform-token");
        h.set("X-Staff-Id", "1");
        assertThat(
                        http.postForEntity(
                                        "/mall4cloud_platform/sys_user",
                                        new HttpEntity<>(Map.of(), h),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(403);
        assertThat(
                        http.getForEntity("/mall4cloud_platform/sys_user/info", String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(403);
        assertThat(http.getForEntity(VERIFY, String.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void validatesRequiredFieldsAndIdsBeforeWriting() {
        assertThatThrownBy(() -> accounts.createStaff(0, STAFF, "名", "/avatar", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createStaff(1, STAFF, "", "/avatar", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createStaff(1, STAFF, "名", "", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        staff(STAFF, null);
        assertThatThrownBy(() -> accounts.createAccount(1, STAFF, "1234", "123456", 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createAccount(1, STAFF, "platform_1", "123456", 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createAccount(1, STAFF + 1, "platform_1", "123456", 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
