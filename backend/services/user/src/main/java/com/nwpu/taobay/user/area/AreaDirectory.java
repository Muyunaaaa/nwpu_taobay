package com.nwpu.taobay.user.area;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AreaDirectory {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Area(String id, String pid, String name, boolean supported, String message) {}

    // The schema enforces exactly three possible levels. Never expose a hidden ancestor's children.
    private static final String SELECT_VISIBLE = """
            SELECT a.area_code, COALESCE(p.area_code, '0') AS pid, a.name, a.status
              FROM area a
              LEFT JOIN area p ON a.parent_id = p.id
              LEFT JOIN area g ON p.parent_id = g.id
             WHERE a.status <> 'DISABLED'
               AND (a.parent_id IS NULL OR p.status = 'ACTIVE')
               AND (p.parent_id IS NULL OR g.status = 'ACTIVE')
             ORDER BY a.area_code
            """;

    private final JdbcTemplate jdbc;
    private final long ttl;
    private final LongSupplier nanoTime;
    private Snapshot snapshot;
    private long loadedAt;

    @Autowired
    AreaDirectory(JdbcTemplate jdbc, @Value("${area.cache-ttl:PT5M}") Duration lifetime) {
        this(jdbc, lifetime, System::nanoTime);
    }

    AreaDirectory(JdbcTemplate jdbc, Duration lifetime, LongSupplier nanoTime) {
        if (lifetime.isNegative()) throw new IllegalArgumentException("Negative area cache lifetime");
        this.jdbc = jdbc;
        this.ttl = lifetime.toNanos();
        this.nanoTime = nanoTime;
    }

    // Both endpoints share one immutable generation. Only one request reloads an expired snapshot.
    synchronized Snapshot current() {
        if (snapshot == null || nanoTime.getAsLong() - loadedAt >= ttl) {
            var areas = jdbc.query(SELECT_VISIBLE, (row, index) -> {
                boolean supported = "ACTIVE".equals(row.getString("status"));
                return new Area(row.getString("area_code"), row.getString("pid"), row.getString("name"),
                        supported, supported ? null : "暂不支持");
            });
            snapshot = new Snapshot(List.copyOf(areas),
                    areas.stream().collect(Collectors.groupingBy(Area::pid, Collectors.toUnmodifiableList())),
                    areas.stream().filter(a -> !a.supported()).map(Area::id).collect(Collectors.toUnmodifiableSet()));
            loadedAt = nanoTime.getAsLong();
        }
        return snapshot;
    }

    record Snapshot(List<Area> areas, Map<String, List<Area>> children, Set<String> unsupported) {
        Snapshot {
            children = Map.copyOf(children);
        }
    }
}
