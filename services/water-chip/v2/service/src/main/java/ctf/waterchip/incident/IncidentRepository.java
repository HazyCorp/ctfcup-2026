package ctf.waterchip.incident;

import java.sql.PreparedStatement;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import ctf.waterchip.common.Times;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class IncidentRepository {

    private static final String COLUMNS = "id, chip_id, report_id, owner_id, type, status, comment,"
            + " created_at, updated_at, resolved_at";

    private static final RowMapper<Incident> MAPPER = (rs, rowNum) -> new Incident(
            rs.getLong("id"),
            rs.getLong("chip_id"),
            (Long) rs.getObject("report_id", Long.class),
            rs.getLong("owner_id"),
            IncidentType.valueOf(rs.getString("type")),
            IncidentStatus.valueOf(rs.getString("status")),
            rs.getString("comment"),
            Times.utc(rs.getObject("created_at", OffsetDateTime.class)),
            Times.utc(rs.getObject("updated_at", OffsetDateTime.class)),
            Times.utc(rs.getObject("resolved_at", OffsetDateTime.class)));

    private final JdbcTemplate jdbc;

    public IncidentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Incident insert(long chipId, long reportId, long ownerId, IncidentType type) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO incidents (chip_id, report_id, owner_id, type, status) VALUES (?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, chipId);
            ps.setLong(2, reportId);
            ps.setLong(3, ownerId);
            ps.setString(4, type.name());
            ps.setString(5, IncidentStatus.OPEN.name());
            return ps;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) {
            throw new IllegalStateException("incident insert did not return an id");
        }
        return findById(id.longValue()).orElseThrow();
    }

    public Optional<Incident> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM incidents WHERE id = ?", MAPPER, id)
                .stream().findFirst();
    }

    public List<Incident> findByOwner(long ownerId, IncidentStatus status) {
        if (status != null) {
            return jdbc.query("SELECT " + COLUMNS + " FROM incidents WHERE owner_id = ? AND status = ?"
                    + " ORDER BY created_at DESC, id DESC LIMIT 100", MAPPER, ownerId, status.name());
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM incidents WHERE owner_id = ?"
                + " ORDER BY created_at DESC, id DESC LIMIT 100", MAPPER, ownerId);
    }

    public int countOpenByChip(long chipId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM incidents WHERE chip_id = ? AND status IN ('OPEN', 'ACKNOWLEDGED')",
                Integer.class, chipId);
        return count == null ? 0 : count;
    }

    public void updateState(long id, IncidentStatus status, String comment, OffsetDateTime resolvedAt) {
        jdbc.update("UPDATE incidents SET status = ?, comment = ?, resolved_at = ?, updated_at = ?"
                + " WHERE id = ?", status.name(), comment, resolvedAt, Times.now(), id);
    }
}
