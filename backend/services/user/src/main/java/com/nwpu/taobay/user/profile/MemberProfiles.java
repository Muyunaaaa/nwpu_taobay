package com.nwpu.taobay.user.profile;

import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class MemberProfiles {
    private final JdbcTemplate jdbc;

    public MemberProfiles(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<Profile> findActive(long memberId) {
        return jdbc.query("""
                SELECT id, phone, membership_level, points, created_at
                FROM member_account WHERE id = ? AND status = 'ACTIVE'
                """, (row, index) -> new Profile(Long.toString(row.getLong("id")), row.getString("phone"),
                row.getString("membership_level"), Long.toString(row.getLong("points")),
                row.getTimestamp("created_at").toInstant()), memberId).stream().findFirst();
    }

    public record Profile(String memberId, String phone, String membershipLevel, String points, Instant createdAt) { }
}
