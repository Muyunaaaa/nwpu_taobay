package com.nwpu.taobay.platform.account;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Trusted persistence boundary, never exposed as a provisioning HTTP endpoint. Write callers must
 * authenticate the platform operator, authorize the exact staff/account operation through platform
 * RBAC, and obtain new staff IDs from Leaf before invoking this bean. The actor ID is audit data,
 * not proof of authorization. Initial provisioning requires an explicitly trusted operator process.
 */
@Service
@Profile("platform-db")
public class PlatformAccounts {
    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final String missingAccountHash = passwords.encode("missing-platform-account");

    public PlatformAccounts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void createStaff(
            long actorId,
            long staffId,
            String nickname,
            String avatar,
            String employeeNumber,
            String phone) {
        requireIds(actorId, staffId);
        if (nickname == null
                || nickname.isBlank()
                || avatar == null
                || avatar.isBlank()
                || (employeeNumber != null
                        && employeeNumber.codePointCount(0, employeeNumber.length()) > 255)) {
            throw new IllegalArgumentException(
                    "Nickname and avatar are required; employee number limit is 255 characters");
        }
        jdbc.update(
                """
                INSERT INTO platform_staff (staff_id, nickname, avatar, employee_number, phone)
                VALUES (?, ?, ?, ?, ?)
                """,
                staffId,
                nickname,
                avatar,
                employeeNumber == null || employeeNumber.isBlank() ? null : employeeNumber,
                phone);
        audit(actorId, staffId, "CREATE_STAFF", "Staff profile created");
    }

    @Transactional
    public void createAccount(
            long actorId, long staffId, String username, String password, int status) {
        requireIds(actorId, staffId);
        validate(username, password, status);
        requireChanged(
                jdbc.update(
                        """
INSERT INTO platform_staff_account (staff_id, username, password_hash, status)
SELECT staff_id, ?, ?, ? FROM platform_staff WHERE staff_id = ?
""",
                        username,
                        passwords.encode(password),
                        status,
                        staffId));
        audit(actorId, staffId, "CREATE_ACCOUNT", "username=" + username + ";status=" + status);
    }

    /** A null password preserves the existing hash; every save revokes older sessions. */
    @Transactional
    public void updateAccount(
            long actorId, long staffId, String username, String password, int status) {
        requireIds(actorId, staffId);
        if (!validUsername(username)
                || (password != null && !validPassword(password))
                || (status != 0 && status != 1))
            throw new IllegalArgumentException("Invalid account fields");
        var existing =
                jdbc.queryForList(
                        "SELECT staff_id FROM platform_staff_account WHERE staff_id = ? FOR UPDATE",
                        Long.class,
                        staffId);
        if (existing.isEmpty())
            throw new IllegalArgumentException("Platform account is unavailable");
        jdbc.update(
                """
                UPDATE platform_staff_account
                SET username = ?, password_hash = COALESCE(?, password_hash), status = ?,
                    credential_version = credential_version + 1
                WHERE staff_id = ?
                """,
                username,
                password == null ? null : passwords.encode(password),
                status,
                staffId);
        audit(
                actorId,
                staffId,
                "UPDATE_ACCOUNT",
                "username="
                        + username
                        + ";status="
                        + status
                        + ";passwordChanged="
                        + (password != null));
    }

    @Transactional
    public void deleteStaff(long actorId, long staffId) {
        requireIds(actorId, staffId);
        requireChanged(jdbc.update("DELETE FROM platform_staff WHERE staff_id = ?", staffId));
        jdbc.update(
                "INSERT INTO platform_staff_cleanup_outbox(staff_id, operator_id) VALUES (?, ?)",
                staffId,
                actorId);
        audit(
                actorId,
                staffId,
                "DELETE_STAFF",
                "Staff profile and account deleted; role cleanup queued");
    }

    public boolean staffExists(long staffId) {
        return jdbc.queryForObject(
                        "SELECT COUNT(*) FROM platform_staff WHERE staff_id = ?",
                        Integer.class,
                        staffId)
                == 1;
    }

    public Optional<Identity> verifyPassword(String username, String password) {
        if (!validUsername(username) || !validPassword(password)) return Optional.empty();
        var rows =
                jdbc.query(
                        """
                        SELECT staff_id, password_hash, status, credential_version
                        FROM platform_staff_account WHERE username = ?
                        """,
                        (row, index) ->
                                new StoredAccount(
                                        row.getLong("staff_id"),
                                        row.getString("password_hash"),
                                        row.getInt("status"),
                                        row.getLong("credential_version")),
                        username);
        if (rows.isEmpty()) {
            passwords.matches(password, missingAccountHash);
            return Optional.empty();
        }
        var account = rows.get(0);
        boolean matches = passwords.matches(password, account.hash());
        return matches && account.status() == 1
                ? activeIdentity(account.staffId(), account.version())
                : Optional.empty();
    }

    public Optional<Identity> activeIdentity(long staffId, long version) {
        return jdbc
                .query(
                        """
                        SELECT staff_id, credential_version FROM platform_staff_account
                        WHERE staff_id = ? AND status = 1 AND credential_version = ?
                        """,
                        (row, index) ->
                                new Identity(
                                        Long.toString(row.getLong("staff_id")),
                                        Long.toString(row.getLong("credential_version"))),
                        staffId,
                        version)
                .stream()
                .findFirst();
    }

    public static boolean validUsername(String text) {
        return text != null && text.matches("[A-Za-z0-9_]{4,16}") && !text.matches("[0-9]+");
    }

    public static boolean validPassword(String text) {
        if (text == null) return false;
        int length = text.codePointCount(0, text.length());
        return length >= 6 && length <= 16;
    }

    private static void validate(String username, String password, int status) {
        if (!validUsername(username) || !validPassword(password) || (status != 0 && status != 1)) {
            throw new IllegalArgumentException("Invalid platform account fields");
        }
    }

    private static void requireIds(long actorId, long staffId) {
        if (actorId <= 0 || staffId <= 0)
            throw new IllegalArgumentException("Positive operator and Leaf staff IDs required");
    }

    private static void requireChanged(int changed) {
        if (changed != 1)
            throw new IllegalArgumentException("Platform staff or account is unavailable");
    }

    private void audit(long actorId, long staffId, String action, String content) {
        jdbc.update(
                """
                INSERT INTO platform_staff_audit (id, staff_id, actor_id, action, content)
                VALUES (?, ?, ?, ?, ?)
                """,
                UUID.randomUUID().toString(),
                staffId,
                actorId,
                action,
                content);
    }

    public record Identity(String staffId, String credentialVersion) {}

    private record StoredAccount(long staffId, String hash, int status, long version) {
        @Override
        public String toString() {
            return "StoredAccount[redacted]";
        }
    }
}
