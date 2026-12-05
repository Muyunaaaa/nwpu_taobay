package com.nwpu.taobay.user.account;

import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Internal account persistence; callers must verify registration codes before creating accounts. */
@Service
public class MemberAccounts {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final String missingAccountHash = passwords.encode("missing-account-placeholder");

    public MemberAccounts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long create(String phone, String password, String registrationChannel) {
        if (phone == null || !phone.matches("1[3-9][0-9]{9}")) {
            throw new IllegalArgumentException("A valid mainland China mobile number is required");
        }
        validatePassword(password);
        if (registrationChannel == null || registrationChannel.isBlank()
                || registrationChannel.length() > 32) {
            throw new IllegalArgumentException("Registration channel must contain 1 to 32 characters");
        }

        String hash = passwords.encode(password);
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO member_account (phone, password_hash, registration_channel)
                    VALUES (?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, phone);
            statement.setString(2, hash);
            statement.setString(3, registrationChannel);
            return statement;
        }, key);
        Number id = key.getKey();
        if (id == null) {
            throw new IllegalStateException("Database did not return the new member ID");
        }
        return id.longValue();
    }

    /** Returns only a member ID, never the stored hash. Login throttling belongs to auth. */
    public OptionalLong verifyPassword(String phone, String password) {
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            return OptionalLong.empty();
        }
        List<OptionalLong> matches = jdbc.query("""
                SELECT id, password_hash, status FROM member_account WHERE phone = ?
                """, (row, index) -> {
                    boolean correct = passwords.matches(password, row.getString("password_hash"));
                    return correct && "ACTIVE".equals(row.getString("status"))
                            ? OptionalLong.of(row.getLong("id")) : OptionalLong.empty();
                }, phone);
        if (matches.isEmpty()) {
            passwords.matches(password, missingAccountHash);
            return OptionalLong.empty();
        }
        return matches.get(0);
    }

    private static void validatePassword(String password) {
        if (password == null || password.length() < 6 || password.length() > 20) {
            throw new IllegalArgumentException("Password must contain 6 to 20 characters");
        }
        int types = 0;
        if (password.chars().anyMatch(Character::isLowerCase)) types++;
        if (password.chars().anyMatch(Character::isUpperCase)) types++;
        if (password.chars().anyMatch(Character::isDigit)) types++;
        if (password.chars().anyMatch(c -> !Character.isLetterOrDigit(c)
                && !Character.isWhitespace(c))) types++;
        if (types < 2) {
            throw new IllegalArgumentException("Password must include at least two character types");
        }
    }
}
