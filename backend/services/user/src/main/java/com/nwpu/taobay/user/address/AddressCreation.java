package com.nwpu.taobay.user.address;

import com.nwpu.taobay.user.registration.LeafClient;
import feign.FeignException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class AddressCreation {
    private static final String ACTIVE_PATH = """
            FROM area d
            JOIN area c ON c.id = d.parent_id
            JOIN area p ON p.id = c.parent_id
            WHERE d.area_code = ? AND d.area_level = 3
              AND d.status = 'ACTIVE' AND c.status = 'ACTIVE' AND p.status = 'ACTIVE'
            """;

    private final JdbcTemplate jdbc;
    private final LeafClient leaf;

    AddressCreation(JdbcTemplate jdbc, LeafClient leaf) {
        this.jdbc = jdbc;
        this.leaf = leaf;
    }

    long create(long memberId, String recipient, String phone, String districtId, String detail) {
        // Reject unavailable areas before calling Leaf, without holding locks during the HTTP call.
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 " + ACTIVE_PATH + ")",
                Boolean.class, districtId))) {
            throw unavailableArea();
        }
        long id = nextId();
        // Recheck the live hierarchy and account in the write itself, not against the picker cache.
        int inserted = jdbc.update("""
                INSERT INTO member_address (id, member_id, recipient, phone, district_id, detail)
                SELECT ?, ?, ?, ?, d.id, ?
                """ + ACTIVE_PATH + """
                AND EXISTS (SELECT 1 FROM member_account WHERE id = ? AND status = 'ACTIVE')
                """, id, memberId, recipient, phone, detail, districtId, memberId);
        if (inserted == 0) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM member_account WHERE id = ? AND status = 'ACTIVE')",
                    Boolean.class, memberId))) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Inactive member");
            }
            throw unavailableArea();
        }
        return id;
    }

    private long nextId() {
        try {
            String value = leaf.nextId("member_address");
            if (value == null || !value.matches("[1-9][0-9]{0,18}")) {
                throw new NumberFormatException("Invalid address ID");
            }
            return Long.parseLong(value);
        } catch (FeignException | NumberFormatException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Address ID unavailable");
        }
    }

    private static ResponseStatusException unavailableArea() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请选择支持配送的区县");
    }
}
