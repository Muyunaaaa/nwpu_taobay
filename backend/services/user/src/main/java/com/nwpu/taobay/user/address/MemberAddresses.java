package com.nwpu.taobay.user.address;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

@Service
public class MemberAddresses {
    // Keep saved addresses visible even when a parent is no longer selectable.
    private static final String OWNED_ADDRESSES = """
                SELECT a.id, a.recipient, a.phone, a.detail,
                       p.area_code AS province_code, p.name AS province_name,
                       c.area_code AS city_code, c.name AS city_name,
                       d.area_code AS district_code, d.name AS district_name,
                       (p.status = 'ACTIVE' AND c.status = 'ACTIVE' AND d.status = 'ACTIVE') AS supported
                FROM member_address a
                JOIN area d ON d.id = a.district_id
                JOIN area c ON c.id = d.parent_id
                JOIN area p ON p.id = c.parent_id
                WHERE a.member_id = ?
                """;
    private static final RowMapper<Address> ADDRESS = (row, index) ->
            new Address(row.getString("id"), row.getString("recipient"),
                row.getString("phone"), row.getString("province_code"), row.getString("province_name"),
                row.getString("city_code"), row.getString("city_name"), row.getString("district_code"),
                row.getString("district_name"), row.getString("detail"), row.getBoolean("supported"));

    private final JdbcTemplate jdbc;

    public MemberAddresses(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Address> list(long memberId) {
        return jdbc.query(OWNED_ADDRESSES + "ORDER BY a.id DESC", ADDRESS, memberId);
    }

    public Optional<Address> find(long memberId, long addressId) {
        return jdbc.query(OWNED_ADDRESSES + "AND a.id = ?", ADDRESS, memberId, addressId).stream().findFirst();
    }

    public record Address(String addressId, String recipient, String phone, String provinceId, String provinceName,
            String cityId, String cityName, String districtId, String districtName, String detail, boolean supported) { }
}
