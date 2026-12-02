package ctf.waterchip.diagnostic;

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
public class DiagnosticReportRepository {

    private static final String COLUMNS = "id, chip_id, owner_id, ph, turbidity, radiation, temperature,"
            + " quality_index, filter_wear_percent, status, failure_risk, recommended_mode, diagnostic,"
            + " created_at";

    private static final RowMapper<DiagnosticReport> MAPPER = (rs, rowNum) -> new DiagnosticReport(
            rs.getLong("id"),
            rs.getLong("chip_id"),
            rs.getLong("owner_id"),
            rs.getDouble("ph"),
            rs.getDouble("turbidity"),
            rs.getDouble("radiation"),
            rs.getDouble("temperature"),
            rs.getInt("quality_index"),
            rs.getInt("filter_wear_percent"),
            rs.getString("status"),
            rs.getString("failure_risk"),
            rs.getString("recommended_mode"),
            rs.getString("diagnostic"),
            Times.utc(rs.getObject("created_at", OffsetDateTime.class)));

    private final JdbcTemplate jdbc;

    public DiagnosticReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public DiagnosticReport insert(long chipId, long ownerId, double ph, double turbidity,
                                   double radiation, double temperature, int qualityIndex,
                                   int filterWearPercent, String status, String failureRisk,
                                   String recommendedMode, String diagnostic) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO diagnostic_reports (chip_id, owner_id, ph, turbidity, radiation,"
                            + " temperature, quality_index, filter_wear_percent, status, failure_risk,"
                            + " recommended_mode, diagnostic) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, chipId);
            ps.setLong(2, ownerId);
            ps.setDouble(3, ph);
            ps.setDouble(4, turbidity);
            ps.setDouble(5, radiation);
            ps.setDouble(6, temperature);
            ps.setInt(7, qualityIndex);
            ps.setInt(8, filterWearPercent);
            ps.setString(9, status);
            ps.setString(10, failureRisk);
            ps.setString(11, recommendedMode);
            ps.setString(12, diagnostic);
            return ps;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) {
            throw new IllegalStateException("report insert did not return an id");
        }
        return findById(id.longValue()).orElseThrow();
    }

    public Optional<DiagnosticReport> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM diagnostic_reports WHERE id = ?", MAPPER, id)
                .stream().findFirst();
    }

    public List<DiagnosticReport> findByChip(long chipId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM diagnostic_reports WHERE chip_id = ?"
                + " ORDER BY created_at DESC, id DESC LIMIT 100", MAPPER, chipId);
    }

    public Optional<DiagnosticReport> findLatestByChip(long chipId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM diagnostic_reports WHERE chip_id = ?"
                + " ORDER BY created_at DESC, id DESC LIMIT 1", MAPPER, chipId).stream().findFirst();
    }
}
