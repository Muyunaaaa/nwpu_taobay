package com.nwpu.taobay.user;

import com.nwpu.taobay.user.account.MemberAccounts;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MemberAccountsTests {
    private static final String PHONE = "13800000001";
    private static final String PASSWORD = "Member123!";
    @Autowired MemberAccounts accounts;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void removeTestAccounts() {
        jdbc.update("DELETE FROM member_account WHERE phone IN (?, ?)", PHONE, "13800000002");
    }

    @Test
    void persistsHashedCredentialsAndRegistrationMetadata() {
        long id = 1001L;
        accounts.create(id, PHONE, PASSWORD, "WEB");
        var row = jdbc.queryForMap("SELECT * FROM member_account WHERE id = ?", id);
        String hash = (String) row.get("password_hash");
        assertThat(hash).isNotEqualTo(PASSWORD).startsWith("$2a$12$");
        assertThat(new BCryptPasswordEncoder().matches(PASSWORD, hash)).isTrue();
        assertThat(row.get("phone")).isEqualTo(PHONE);
        assertThat(row.get("registration_channel")).isEqualTo("WEB");
        assertThat(row.get("membership_level")).isEqualTo("ORDINARY");
        assertThat(((Number) row.get("points")).longValue()).isZero();
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(row.get("created_at")).isNotNull();
        assertThat(accounts.verifyPassword(PHONE, PASSWORD)).hasValue(id);
    }

    @Test
    void saltsIdenticalPasswordsIndependently() {
        long first = 1001L;
        long second = 1002L;
        accounts.create(first, PHONE, PASSWORD, "WEB");
        accounts.create(second, "13800000002", PASSWORD, "MOBILE");
        assertThat(first).isNotEqualTo(second);
        var hashes = jdbc.queryForList("""
                SELECT password_hash FROM member_account WHERE id IN (?, ?)
                """, String.class, first, second);
        assertThat(hashes).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void rejectsWrongUnknownAndDisabledCredentials() {
        long id = 1001L;
        accounts.create(id, PHONE, PASSWORD, "WEB");
        assertThat(accounts.verifyPassword(PHONE, "Wrong123!")).isEmpty();
        assertThat(accounts.verifyPassword("13800000002", PASSWORD)).isEmpty();
        assertThat(accounts.verifyPassword(PHONE, null)).isEmpty();
        assertThat(accounts.verifyPassword(PHONE, "a".repeat(73))).isEmpty();
        jdbc.update("UPDATE member_account SET status = 'DISABLED' WHERE id = ?", id);
        assertThat(accounts.verifyPassword(PHONE, PASSWORD)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a12345", "a1a1a1a1a1a1a1a1a1a1"})
    void acceptsPasswordLengthBoundaries(String password) {
        accounts.create(1001L, PHONE, password, "WEB");
        assertThat(accounts.verifyPassword(PHONE, password)).hasValue(1001L);
    }

    @Test
    void preventsDuplicatePhonesDuringConcurrentCreation() throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        var ids = new AtomicLong(1000L);
        try {
            var task = (java.util.concurrent.Callable<Boolean>) () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                try {
                    accounts.create(ids.incrementAndGet(), PHONE, PASSWORD, "WEB");
                    return true;
                } catch (DuplicateKeyException expected) {
                    return false;
                }
            };
            var first = workers.submit(task);
            var second = workers.submit(task);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS) ^ second.get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_account WHERE phone = ?",
                    Integer.class, PHONE)).isEqualTo(1);
        } finally {
            start.countDown();
            workers.shutdownNow();
            workers.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void rejectsInvalidAccountInputBeforeWriting() {
        assertThatThrownBy(() -> accounts.create(1001L, "123", PASSWORD, "WEB"))
                .isInstanceOf(IllegalArgumentException.class);
        for (String invalid : new String[]{"Aa12!", "12345678", "Abcdef", PHONE, "a1".repeat(10) + "a"}) {
            assertThatThrownBy(() -> accounts.create(1001L, PHONE, invalid, "WEB"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> accounts.create(1001L, PHONE, PASSWORD, " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.create(1001L, PHONE, PASSWORD, "x".repeat(33)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.create(0L, PHONE, PASSWORD, "WEB"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_account WHERE phone = ?",
                Integer.class, PHONE)).isZero();
    }
}
