package com.nwpu.taobay.multishop.account;

import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Persistence boundary. Write callers must first authorize the actor and shop through RBAC. */
@Service
@Profile("shop-db")
public class ShopAccounts {
    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final String missingAccountHash = passwords.encode("missing-shop-account");

    public ShopAccounts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void createStaff(long actorId, long shopId, long staffId, String nickname,
            String avatar, String employeeNumber, String phone) {
        requireIds(actorId, shopId, staffId);
        if (nickname == null || nickname.isBlank() || avatar == null || avatar.isBlank()
                || employeeNumber == null || employeeNumber.isBlank()
                || employeeNumber.codePointCount(0, employeeNumber.length()) > 255
                || phone == null || !phone.matches("1[3-9][0-9]{9}")) {
            throw new IllegalArgumentException("Valid staff profile fields are required");
        }
        jdbc.update("""
                INSERT INTO shop_staff (staff_id, shop_id, nickname, avatar, employee_number, phone)
                VALUES (?, ?, ?, ?, ?, ?)
                """, staffId, shopId, nickname, avatar, employeeNumber, phone);
        audit(actorId, shopId, staffId, "CREATE_STAFF", "Staff profile created");
    }

    @Transactional
    public void createAccount(long actorId, long shopId, long staffId, String username,
            String password, int status) {
        requireIds(actorId, shopId, staffId);
        validateAccountText(username);
        validateAccountText(password);
        if (status != 0 && status != 1) throw new IllegalArgumentException("Status must be 0 or 1");
        int changed = jdbc.update("""
                INSERT INTO shop_staff_account (staff_id, username, password_hash, status)
                SELECT staff_id, ?, ?, ? FROM shop_staff WHERE shop_id = ? AND staff_id = ?
                """, username, passwords.encode(password), status, shopId, staffId);
        requireChanged(changed);
        audit(actorId, shopId, staffId, "CREATE_ACCOUNT", "username=" + username + ";status=" + status);
    }

    /** A null password preserves the existing hash when editing an account. */
    @Transactional
    public void updateAccount(long actorId, long shopId, long staffId, String username,
            String password, int status) {
        requireIds(actorId, shopId, staffId);
        validateAccountText(username);
        if (password != null) validateAccountText(password);
        if (status != 0 && status != 1) throw new IllegalArgumentException("Status must be 0 or 1");
        // Lock the scoped account before updating: affected-row counts may be zero for a valid no-op save.
        var existing = jdbc.queryForList("""
                SELECT a.staff_id FROM shop_staff_account a JOIN shop_staff s ON s.staff_id = a.staff_id
                WHERE s.shop_id = ? AND s.staff_id = ? FOR UPDATE
                """, Long.class, shopId, staffId);
        if (existing.isEmpty()) throw new IllegalArgumentException("Staff account is unavailable in this shop");
        String hash = password == null ? null : passwords.encode(password);
        jdbc.update("""
                UPDATE shop_staff_account a JOIN shop_staff s ON s.staff_id = a.staff_id
                SET a.username = ?, a.password_hash = COALESCE(?, a.password_hash), a.status = ?, a.credential_version = a.credential_version + 1
                WHERE s.shop_id = ? AND s.staff_id = ?
                """, username, hash, status, shopId, staffId);
        audit(actorId, shopId, staffId, "UPDATE_ACCOUNT",
                "username=" + username + ";status=" + status + ";passwordChanged=" + (password != null));
    }

    @Transactional
    public void deleteStaff(long actorId, long shopId, long staffId) {
        requireIds(actorId, shopId, staffId);
        requireChanged(jdbc.update("DELETE FROM shop_staff WHERE shop_id = ? AND staff_id = ?", shopId, staffId));
        audit(actorId, shopId, staffId, "DELETE_STAFF", "Staff profile and account deleted");
    }

    /** Returns server-owned staff/shop identity only; never a password hash or role assertion. */
    public Optional<Identity> verifyPassword(String username, String password) {
        if (!validAccountText(username) || !validAccountText(password)) return Optional.empty();
        var rows = jdbc.query("""
                SELECT a.staff_id, s.shop_id, a.password_hash, a.status, a.credential_version
                FROM shop_staff_account a JOIN shop_staff s ON s.staff_id = a.staff_id
                WHERE a.username = ?
                """, (row, index) -> new StoredAccount(row.getLong("staff_id"), row.getLong("shop_id"),
                row.getString("password_hash"), row.getInt("status"), row.getLong("credential_version")), username);
        if (rows.isEmpty()) {
            passwords.matches(password, missingAccountHash);
            return Optional.empty();
        }
        var account = rows.get(0);
        boolean matches = passwords.matches(password, account.hash());
        return matches && account.status() == 1
                ? activeIdentity(account.staffId(), account.shopId(), account.version())
                : Optional.empty();
    }

    public Optional<Identity> activeIdentity(long staffId, long shopId, long version) {
        return jdbc.query("""
                SELECT a.staff_id, s.shop_id, a.credential_version
                FROM shop_staff_account a JOIN shop_staff s ON s.staff_id = a.staff_id
                WHERE a.staff_id = ? AND s.shop_id = ? AND a.status = 1 AND a.credential_version = ?
                """, (row, index) -> new Identity(Long.toString(row.getLong("staff_id")),
                Long.toString(row.getLong("shop_id")), Long.toString(row.getLong("credential_version"))),
                staffId, shopId, version).stream().findFirst();
    }

    public static boolean validAccountText(String text) {
        return text != null && text.matches("[A-Za-z0-9_]{4,16}") && !text.matches("[0-9]+");
    }

    private static void validateAccountText(String text) {
        if (!validAccountText(text)) {
            throw new IllegalArgumentException("Account fields require 4-16 letters, digits or underscores, not digits alone");
        }
    }

    private static void requireIds(long actorId, long shopId, long staffId) {
        if (actorId <= 0 || shopId <= 0 || staffId <= 0) {
            throw new IllegalArgumentException("Positive actor, shop and Leaf staff IDs are required");
        }
    }

    private static void requireChanged(int changed) {
        if (changed != 1) throw new IllegalArgumentException("Staff account is unavailable in this shop");
    }

    private void audit(long actorId, long shopId, long staffId, String action, String content) {
        jdbc.update("""
                INSERT INTO shop_staff_audit (id, shop_id, staff_id, actor_id, action, content)
                VALUES (?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID().toString(), shopId, staffId, actorId, action, content);
    }

    public record Identity(String staffId, String shopId, String credentialVersion) { }

    private record StoredAccount(long staffId, long shopId, String hash, int status, long version) {
        @Override public String toString() { return "StoredAccount[redacted]"; }
    }
}
