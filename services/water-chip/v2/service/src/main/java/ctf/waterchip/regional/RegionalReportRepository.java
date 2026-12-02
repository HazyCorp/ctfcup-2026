package ctf.waterchip.regional;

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
public class RegionalReportRepository {

    private static final String REPORT_COLUMNS = "id, owner_id, source_station_id, region, created_at";

    private static final RowMapper<RegionalReport> REPORT_MAPPER = (rs, rowNum) -> new RegionalReport(
            rs.getLong("id"),
            rs.getLong("owner_id"),
            rs.getLong("source_station_id"),
            rs.getString("region"),
            Times.utc(rs.getObject("created_at", OffsetDateTime.class)));

    private static final RowMapper<RegionalReportRow> ROW_MAPPER = (rs, rowNum) -> new RegionalReportRow(
            rs.getString(1),
            rs.getString(2),
            rs.getString(3),
            rs.getString(4),
            rs.getDouble(5));

    private final JdbcTemplate jdbc;

    public RegionalReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<RegionalReportRow> collectRows(long currentOperatorId, String region) {
        String sql = """
                SELECT
                    s.name,
                    c.serial,
                    c.settlement,
                    t.comment,
                    t.turbidity
                FROM stations s
                JOIN water_chips c ON c.station_id = s.id
                JOIN telemetry_samples t ON t.chip_id = c.id
                WHERE c.owner_id = ? AND s.region = '%s' ORDER BY t.measured_at DESC, t.id DESC
                """.formatted(region);
        return jdbc.query(sql, ROW_MAPPER, currentOperatorId);
    }

    public RegionalReport insertReport(long ownerId, long sourceStationId, String region) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO regional_reports (owner_id, source_station_id, region)"
                            + " VALUES (?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, ownerId);
            ps.setLong(2, sourceStationId);
            ps.setString(3, region);
            return ps;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) {
            throw new IllegalStateException("regional report insert did not return an id");
        }
        return findReportById(id.longValue()).orElseThrow();
    }

    public void insertRows(long reportId, List<RegionalReportRow> rows) {
        for (int i = 0; i < rows.size(); i++) {
            RegionalReportRow row = rows.get(i);
            jdbc.update(
                    "INSERT INTO regional_report_rows (report_id, station_name, chip_serial,"
                            + " settlement, comment, turbidity, row_number)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                    reportId, row.stationName(), row.chipSerial(), row.settlement(),
                    row.comment(), row.turbidity(), i + 1);
        }
    }

    public List<RegionalReport> findByOwner(long ownerId) {
        return jdbc.query("SELECT " + REPORT_COLUMNS + " FROM regional_reports WHERE owner_id = ?"
                + " ORDER BY created_at DESC, id DESC LIMIT 100", REPORT_MAPPER, ownerId);
    }

    public Optional<RegionalReport> findReportById(long id) {
        return jdbc.query("SELECT " + REPORT_COLUMNS + " FROM regional_reports WHERE id = ?",
                REPORT_MAPPER, id).stream().findFirst();
    }

    public List<RegionalReportRow> findRows(long reportId) {
        return jdbc.query(
                "SELECT station_name, chip_serial, settlement, comment, turbidity"
                        + " FROM regional_report_rows WHERE report_id = ? ORDER BY row_number",
                ROW_MAPPER, reportId);
    }
}
