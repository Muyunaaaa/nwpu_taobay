package com.nwpu.taobay.user.area;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.StatementCallback;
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

    private static final long RETRY_DELAY = Duration.ofSeconds(5).toNanos();
    private static final int QUERY_TIMEOUT_SECONDS = 2;
    private static final int NETWORK_TIMEOUT_MS = 4000;
    private final JdbcTemplate jdbc;
    private final long ttl;
    private final LongSupplier nanoTime;
    private FutureTask<Snapshot> refresh;
    private volatile long expiresAt;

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

    // Only select the shared task under lock. FutureTask runs the query once, outside the lock.
    private synchronized FutureTask<Snapshot> currentTask() {
        if (refresh == null || (refresh.isDone() && nanoTime.getAsLong() - expiresAt >= 0)) {
            refresh = new FutureTask<>(this::load);
        }
        return refresh;
    }

    Snapshot current() {
        var task = currentTask();
        task.run();
        try {
            return task.get(1, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new DataAccessResourceFailureException("Area refresh still in progress", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DataAccessResourceFailureException("Interrupted waiting for area refresh", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException failure) throw failure;
            if (e.getCause() instanceof Error error) throw error;
            throw new IllegalStateException(e.getCause());
        }
    }

    private Snapshot load() {
        try {
            var areas = jdbc.execute((StatementCallback<List<Area>>) AreaDirectory::readAreas);
            var snapshot = new Snapshot(List.copyOf(areas),
                    areas.stream().collect(Collectors.groupingBy(Area::pid, Collectors.toUnmodifiableList())),
                    areas.stream().filter(a -> !a.supported()).map(Area::id).collect(Collectors.toUnmodifiableSet()));
            expiresAt = nanoTime.getAsLong() + ttl;
            return snapshot;
        } catch (DataAccessException failure) {
            expiresAt = nanoTime.getAsLong() + RETRY_DELAY;
            throw failure;
        }
    }

    private static List<Area> readAreas(Statement statement) throws SQLException {
        // The refresh owner runs synchronously. Bound its reads even if query cancellation fails.
        var connection = statement.getConnection();
        int previous = connection.getNetworkTimeout();
        int timeout = previous > 0 ? Math.min(previous, NETWORK_TIMEOUT_MS) : NETWORK_TIMEOUT_MS;
        connection.setNetworkTimeout(Runnable::run, timeout);
        try {
            statement.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
            var areas = new ArrayList<Area>();
            try (var row = statement.executeQuery(SELECT_VISIBLE)) {
                while (row.next()) {
                    boolean supported = "ACTIVE".equals(row.getString("status"));
                    areas.add(new Area(row.getString("area_code"), row.getString("pid"), row.getString("name"),
                            supported, supported ? null : "暂不支持"));
                }
            }
            return areas;
        } finally {
            if (!connection.isClosed()) connection.setNetworkTimeout(Runnable::run, previous);
        }
    }

    record Snapshot(List<Area> areas, Map<String, List<Area>> children, Set<String> unsupported) {
        Snapshot {
            children = Map.copyOf(children);
        }
    }
}
