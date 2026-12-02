package ctf.waterchip.telemetry;

import java.sql.PreparedStatement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import ctf.waterchip.common.Times;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class TelemetryRepository {

    private static final String COLUMNS = "id, chip_id, owner_id, ph, turbidity, radiation,"
            + " temperature, comment, measured_at, created_at";

    private static final RowMapper<TelemetrySample> MAPPER = (rs, rowNum) -> new TelemetrySample(
            rs.getLong("id"),
            rs.getLong("chip_id"),
            rs.getLong("owner_id"),
            rs.getDouble("ph"),
            rs.getDouble("turbidity"),
            rs.getDouble("radiation"),
            rs.getDouble("temperature"),
            rs.getString("comment"),
            Times.utc(rs.getObject("measured_at", OffsetDateTime.class)),
            Times.utc(rs.getObject("created_at", OffsetDateTime.class)));

    private final JdbcTemplate jdbc;

    public TelemetryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public TelemetrySample insert(long chipId, long ownerId, double ph, double turbidity,
                                  double radiation, double temperature, String comment,
                                  OffsetDateTime measuredAt) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO telemetry_samples (chip_id, owner_id, ph, turbidity, radiation,"
                            + " temperature, comment, measured_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, chipId);
            ps.setLong(2, ownerId);
            ps.setDouble(3, ph);
            ps.setDouble(4, turbidity);
            ps.setDouble(5, radiation);
            ps.setDouble(6, temperature);
            ps.setString(7, comment);
            ps.setObject(8, measuredAt);
            return ps;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) {
            throw new IllegalStateException("telemetry sample insert did not return an id");
        }
        return findById(id.longValue()).orElseThrow();
    }

    public Optional<TelemetrySample> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM telemetry_samples WHERE id = ?", MAPPER, id)
                .stream().findFirst();
    }

    public List<TelemetrySample> findByChip(long chipId, OffsetDateTime from, OffsetDateTime to,
                                            int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT " + COLUMNS + " FROM telemetry_samples WHERE chip_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(chipId);
        appendTimeRange(sql, params, from, to);
        sql.append(" ORDER BY measured_at DESC, id DESC LIMIT ?");
        params.add(limit);
        return jdbc.query(sql.toString(), MAPPER, params.toArray());
    }

    public List<TelemetrySample> searchByOwner(long ownerId, String query, OffsetDateTime from,
                                               OffsetDateTime to, int limit) {
        String pattern = "%" + escapeLike(query.toLowerCase()) + "%";
        StringBuilder sql = new StringBuilder(
                "SELECT " + COLUMNS + " FROM telemetry_samples"
                        + " WHERE owner_id = ? AND LOWER(comment) LIKE ? ESCAPE '\\'");
        List<Object> params = new ArrayList<>();
        params.add(ownerId);
        params.add(pattern);
        appendTimeRange(sql, params, from, to);
        sql.append(" ORDER BY measured_at DESC, id DESC LIMIT ?");
        params.add(limit);
        return jdbc.query(sql.toString(), MAPPER, params.toArray());
    }

    public Optional<TelemetrySample> findLatestByChip(long chipId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM telemetry_samples WHERE chip_id = ?"
                        + " ORDER BY measured_at DESC, id DESC LIMIT 1", MAPPER, chipId)
                .stream().findFirst();
    }

    private void appendTimeRange(StringBuilder sql, List<Object> params,
                                 OffsetDateTime from, OffsetDateTime to) {
        if (from != null) {
            sql.append(" AND measured_at >= ?");
            params.add(from);
        }
        if (to != null) {
            sql.append(" AND measured_at <= ?");
            params.add(to);
        }
    }

    private String escapeLike(String value) {
        StringBuilder escaped = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '%' || c == '_') {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }
}
