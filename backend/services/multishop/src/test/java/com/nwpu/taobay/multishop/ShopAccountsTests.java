package com.nwpu.taobay.multishop;

import com.nwpu.taobay.multishop.account.ShopAccounts;
import com.nwpu.taobay.multishop.account.ShopCredentialController;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ActiveProfiles("shop-db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "login.service-token=shop-credential-test-secret-at-least-32",
        "spring.datasource.url=jdbc:tc:mysql:8.4:///multishop_test?useAffectedRows=true",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.datasource.username=test",
        "spring.datasource.password=test"})
class ShopAccountsTests {
    private static final long STAFF = 9007199254740993L;
    private static final String SECRET = "shop-credential-test-secret-at-least-32";
    private static final String PATH = "/internal/shop-credentials/verify";
    @Autowired ShopAccounts accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestRestTemplate http;

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM shop_staff");
        jdbc.update("DELETE FROM shop_staff_audit");
    }

    private void staff(long shop, long id, String number) {
        accounts.createStaff(1, shop, id, "店员", "/staff/avatar.png", number, "13800000001");
    }

    @Test
    void separatesStaffProfilesFromOptionalAccountsAndReturnsServerOwnedIdentity() {
        staff(101, STAFF, "E01");
        assertThat(accounts.verifyPassword("seller_1", "pass_1")).isEmpty();
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1);
        String hash = jdbc.queryForObject("SELECT password_hash FROM shop_staff_account WHERE staff_id = ?",
                String.class, STAFF);
        assertThat(hash).startsWith("$2a$12$").isNotEqualTo("pass_1");
        assertThat(new BCryptPasswordEncoder().matches("pass_1", hash)).isTrue();
        var identity = accounts.verifyPassword("seller_1", "pass_1").orElseThrow();
        assertThat(identity.staffId()).isEqualTo(Long.toString(STAFF));
        assertThat(identity.shopId()).isEqualTo("101");
        assertThat(accounts.verifyPassword("seller_1", "wrong_1")).isEmpty();
        assertThat(accounts.verifyPassword("missing_1", "pass_1")).isEmpty();
        assertThat(accounts.verifyPassword("SELLER_1", "pass_1")).isEmpty();
        assertThat(jdbc.queryForList("SELECT content FROM shop_staff_audit", String.class))
                .noneMatch(content -> content.contains("pass_1") || content.contains(hash));
    }

    @Test
    void scopesEveryMutationToTheOwningShopAndCascadesDeletedCredentials() {
        staff(101, STAFF, "E01");
        assertThatThrownBy(() -> accounts.createAccount(1, 102, STAFF, "seller_1", "pass_1", 1))
                .isInstanceOf(IllegalArgumentException.class);
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1);
        assertThatThrownBy(() -> accounts.updateAccount(1, 102, STAFF, "hijack_1", "new_1", 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.deleteStaff(1, 102, STAFF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(accounts.verifyPassword("seller_1", "pass_1")).isPresent();
        accounts.deleteStaff(1, 101, STAFF);
        assertThat(accounts.verifyPassword("seller_1", "pass_1")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_staff_account", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_staff_audit", Integer.class)).isEqualTo(3);
    }

    @Test
    void supportsDisablingEnablingAndPasswordRotationWithoutExposingTheHash() {
        staff(101, STAFF, "E01");
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 0);
        assertThat(accounts.verifyPassword("seller_1", "pass_1")).isEmpty();
        accounts.updateAccount(1, 101, STAFF, "seller_1", null, 1);
        assertThat(accounts.verifyPassword("seller_1", "pass_1")).isPresent();
        accounts.updateAccount(1, 101, STAFF, "seller_2", "next_1", 1);
        assertThat(accounts.verifyPassword("seller_1", "pass_1")).isEmpty();
        assertThat(accounts.verifyPassword("seller_2", "pass_1")).isEmpty();
        assertThat(accounts.verifyPassword("seller_2", "next_1")).isPresent();
        accounts.updateAccount(1, 101, STAFF, "seller_2", null, 0);
        assertThat(accounts.verifyPassword("seller_2", "next_1")).isEmpty();
    }

    @Test
    void repeatedUnchangedSaveSucceedsWithAffectedRowCounting() {
        staff(101, STAFF, "E01");
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1);
        // With useAffectedRows=true this JDBC update returns zero although the scoped account exists.
        assertThat(jdbc.update("UPDATE shop_staff_account SET status = 1 WHERE staff_id = ?", STAFF)).isZero();
        accounts.updateAccount(1, 101, STAFF, "seller_1", null, 1);
        accounts.updateAccount(1, 101, STAFF, "seller_1", null, 1);
        assertThat(accounts.verifyPassword("seller_1", "pass_1")).isPresent();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_staff_audit WHERE action = 'UPDATE_ACCOUNT'",
                Integer.class)).isEqualTo(2);
    }

    @Test
    void countsSupplementaryUnicodeCharactersAsSingleEmployeeNumberCharacters() {
        String number = "😀".repeat(255);
        staff(101, STAFF, number);
        assertThat(jdbc.queryForObject("SELECT CHAR_LENGTH(employee_number) FROM shop_staff WHERE staff_id = ?",
                Integer.class, STAFF)).isEqualTo(255);
        assertThatThrownBy(() -> staff(101, STAFF + 1, number + "😀"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void enforcesEmployeeUniquenessWithinShopAndLoginUniquenessAcrossShops() {
        staff(101, STAFF, "E01");
        assertThatThrownBy(() -> staff(101, STAFF + 1, "E01")).isInstanceOf(DuplicateKeyException.class);
        staff(102, STAFF + 1, "E01");
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1);
        assertThatThrownBy(() -> accounts.createAccount(1, 102, STAFF + 1, "seller_1", "pass_2", 1))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_staff_audit", Integer.class)).isEqualTo(3);
    }

    @Test
    void concurrentAccountCreationHasOneWinnerAndNoOrphanAudit() throws Exception {
        staff(101, STAFF, "E01");
        staff(102, STAFF + 1, "E01");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Boolean> first = () -> createConcurrently(ready, start, 101, STAFF);
            java.util.concurrent.Callable<Boolean> second = () -> createConcurrently(ready, start, 102, STAFF + 1);
            var a = workers.submit(first);
            var b = workers.submit(second);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(a.get(15, TimeUnit.SECONDS) ^ b.get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_staff_account", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_staff_audit WHERE action = 'CREATE_ACCOUNT'",
                    Integer.class)).isEqualTo(1);
        } finally {
            start.countDown();
            workers.shutdownNow();
            workers.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private boolean createConcurrently(CountDownLatch ready, CountDownLatch start, long shop, long staff) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
        try {
            accounts.createAccount(1, shop, staff, "seller_1", "pass_1", 1);
            return true;
        } catch (DuplicateKeyException expected) {
            return false;
        }
    }

    @Test
    void identicalPasswordsUseIndependentSalts() {
        staff(101, STAFF, "E01");
        staff(102, STAFF + 1, "E01");
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1);
        accounts.createAccount(1, 102, STAFF + 1, "seller_2", "pass_1", 1);
        assertThat(jdbc.queryForList("SELECT password_hash FROM shop_staff_account", String.class))
                .hasSize(2).doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "aaaaaaaaaaaaaaaaa", "12345", "abcd!", "含中文abc", "abc def", ""})
    void rejectsInvalidUsernameAndPasswordWithMerchantSpecificRules(String invalid) {
        staff(101, STAFF, "E01");
        assertThatThrownBy(() -> accounts.createAccount(1, 101, STAFF, invalid, "pass_1", 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createAccount(1, 101, STAFF, "seller_1", invalid, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_staff_account", Integer.class)).isZero();
    }

    @Test
    void rollsBackMutationIfAuditCannotBeRecorded() {
        staff(101, STAFF, "E01");
        // A deterministic database failure only in this test, restored even after assertion failure.
        jdbc.execute("ALTER TABLE shop_staff_audit RENAME TO shop_staff_audit_unavailable");
        try {
            assertThatThrownBy(() -> accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1))
                    .isInstanceOf(DataAccessException.class);
            assertThat(accounts.verifyPassword("seller_1", "pass_1")).isEmpty();
        } finally {
            jdbc.execute("ALTER TABLE shop_staff_audit_unavailable RENAME TO shop_staff_audit");
        }
    }

    @Test
    void internalEndpointRequiresServiceSecretAndNeverAcceptsCallerSuppliedShopIdentity() {
        staff(101, STAFF, "E01");
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1);
        var input = Map.of("username", "seller_1", "password", "pass_1", "shopId", "999");
        assertThat(http.postForEntity(PATH, input, String.class).getStatusCode().value()).isEqualTo(403);
        var headers = new HttpHeaders();
        headers.set("X-Login-Service-Token", SECRET);
        var response = http.postForEntity(PATH, new HttpEntity<>(input, headers), JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getBody().path("status").asText()).isEqualTo("VALID");
        assertThat(response.getBody().at("/identity/staffId").isTextual()).isTrue();
        assertThat(response.getBody().at("/identity/shopId").asText()).isEqualTo("101");
        assertThat(response.getBody().toString()).doesNotContain("password", "hash", "pass_1");
        var invalid = http.postForEntity(PATH, new HttpEntity<>(
                Map.of("username", "seller_1", "password", "wrong_1"), headers), JsonNode.class);
        assertThat(invalid.getBody().path("status").asText()).isEqualTo("INVALID");
        assertThat(invalid.getBody().path("identity").isNull()).isTrue();
        assertThat(new ShopCredentialController.Credentials("seller_1", "pass_1").toString())
                .doesNotContain("seller_1", "pass_1");
    }

    @Test
    void closesUnimplementedManagementEndpointsEvenWithMemberOrForgedIdentityHeaders() {
        var headers = new HttpHeaders();
        headers.setBearerAuth("forged-member-token");
        headers.set("X-Shop-Id", "101");
        headers.set("X-Login-Service-Token", SECRET);
        assertThat(http.postForEntity("/mall4cloud_multishop/m/shop_user", new HttpEntity<>(Map.of(), headers),
                String.class).getStatusCode().value()).isEqualTo(403);
        assertThat(http.getForEntity("/mall4cloud_multishop/m/shop_user/info", String.class)
                .getStatusCode().value()).isEqualTo(403);
        assertThat(http.getForEntity(PATH, String.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void rejectsMalformedCredentialsAndFailsClosedWhenDatabaseIsUnavailable() {
        var headers = new HttpHeaders();
        headers.set("X-Login-Service-Token", SECRET);
        assertThat(http.postForEntity(PATH, new HttpEntity<>(Map.of("username", "1234", "password", "pass_1"),
                headers), String.class).getStatusCode().value()).isEqualTo(400);
        assertThat(http.postForEntity(PATH, new HttpEntity<>(Map.of("username", "seller_1"), headers),
                String.class).getStatusCode().value()).isEqualTo(400);
        assertThat(http.postForEntity(PATH, new HttpEntity<>(Map.of("username", "seller_1", "password", true),
                headers), String.class).getStatusCode().value()).isEqualTo(400);
        assertThat(http.postForEntity(PATH, new HttpEntity<>(Map.of("username", true, "password", "pass_1"),
                headers), String.class).getStatusCode().value()).isEqualTo(400);
        jdbc.execute("ALTER TABLE shop_staff_account RENAME TO shop_staff_account_unavailable");
        try {
            assertThat(http.postForEntity(PATH, new HttpEntity<>(Map.of("username", "seller_1", "password", "pass_1"),
                    headers), String.class).getStatusCode().value()).isEqualTo(503);
        } finally {
            jdbc.execute("ALTER TABLE shop_staff_account_unavailable RENAME TO shop_staff_account");
        }
    }

    @Test
    void enforcesValidProfilesPositiveIdsAndAccountStatusBeforeWriting() {
        assertThatThrownBy(() -> accounts.createStaff(1, 101, STAFF, "", "/avatar", "E01", "13800000001"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createStaff(1, 101, STAFF, "店员", "", "E01", "13800000001"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createStaff(1, 101, STAFF, "店员", "/avatar", "", "13800000001"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createStaff(1, 101, STAFF, "店员", "/avatar", "E01", "123"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> staff(0, STAFF, "E01")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> staff(101, 0, "E01")).isInstanceOf(IllegalArgumentException.class);
        staff(101, STAFF, "E01");
        assertThatThrownBy(() -> accounts.createAccount(0, 101, STAFF, "user", "pass", 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.createAccount(1, 101, STAFF, "user", "pass", 2))
                .isInstanceOf(IllegalArgumentException.class);
        accounts.createAccount(1, 101, STAFF, "user", "pass", 1);
        accounts.updateAccount(1, 101, STAFF, "abcdefghijklmnop", "abcdefghijklmnop", 1);
        assertThat(accounts.verifyPassword("abcdefghijklmnop", "abcdefghijklmnop")).isPresent();
        assertThatThrownBy(() -> accounts.updateAccount(1, 101, STAFF, "user", "", 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.updateAccount(1, 101, STAFF, "user", null, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void credentialVersionsRejectPreviousIdentityAfterUpdatesDisablingAndDeletion() {
        staff(101, STAFF, "E01");
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1);
        assertThat(accounts.verifyPassword("seller_1", "pass_1").orElseThrow().credentialVersion()).isEqualTo("1");
        assertThat(accounts.activeIdentity(STAFF, 102, 1)).isEmpty();
        accounts.updateAccount(1, 101, STAFF, "seller_1", "next_1", 1);
        assertThat(accounts.activeIdentity(STAFF, 101, 1)).isEmpty();
        assertThat(accounts.verifyPassword("seller_1", "next_1").orElseThrow().credentialVersion()).isEqualTo("2");
        accounts.updateAccount(1, 101, STAFF, "seller_1", null, 0);
        assertThat(accounts.activeIdentity(STAFF, 101, 2)).isEmpty();
        assertThat(accounts.activeIdentity(STAFF, 101, 3)).isEmpty();
        accounts.updateAccount(1, 101, STAFF, "seller_1", null, 1);
        assertThat(accounts.activeIdentity(STAFF, 101, 4)).isPresent();
        accounts.deleteStaff(1, 101, STAFF);
        assertThat(accounts.activeIdentity(STAFF, 101, 4)).isEmpty();
    }

    @Test
    void internalAccountInspectionRequiresSecretAndStrictStringIdentityFields() {
        staff(101, STAFF, "E01");
        accounts.createAccount(1, 101, STAFF, "seller_1", "pass_1", 1);
        String path = "/internal/shop-accounts/inspect";
        var body = Map.of("staffId", Long.toString(STAFF), "shopId", "101", "credentialVersion", "1");
        assertThat(http.postForEntity(path, body, String.class).getStatusCode().value()).isEqualTo(403);
        var headers = new HttpHeaders(); headers.set("X-Login-Service-Token", SECRET);
        var result = http.postForEntity(path, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(result.getBody().path("active").booleanValue()).isTrue();
        assertThat(http.postForEntity(path, new HttpEntity<>(Map.of("staffId", STAFF, "shopId", "101",
                "credentialVersion", "1"), headers), String.class).getStatusCode().value()).isEqualTo(400);
        assertThat(http.postForEntity(path, new HttpEntity<>(Map.of("staffId", Long.toString(STAFF), "shopId", "102",
                "credentialVersion", "1"), headers), JsonNode.class).getBody().path("active").booleanValue()).isFalse();
        accounts.updateAccount(1, 101, STAFF, "seller_1", null, 0);
        assertThat(http.postForEntity(path, new HttpEntity<>(body, headers), JsonNode.class)
                .getBody().path("active").booleanValue()).isFalse();
    }
}
