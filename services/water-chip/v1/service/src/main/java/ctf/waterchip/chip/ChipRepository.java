package ctf.waterchip.chip;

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
public class ChipRepository {

    private static final String COLUMNS = "id, serial, owner_id, station_id, firmware_id, model,"
            + " settlement, purification_mode, recovery_key, status, created_at, updated_at";

    private static final RowMapper<WaterChip> MAPPER = (rs, rowNum) -> new WaterChip(
            rs.getLong("id"),
            rs.getString("serial"),
            rs.getLong("owner_id"),
            (Long) rs.getObject("station_id", Long.class),
            (Long) rs.getObject("firmware_id", Long.class),
            ChipModel.valueOf(rs.getString("model")),
            rs.getString("settlement"),
            PurificationMode.valueOf(rs.getString("purification_mode")),
            rs.getString("recovery_key"),
            ChipStatus.valueOf(rs.getString("status")),
            Times.utc(rs.getObject("created_at", OffsetDateTime.class)),
            Times.utc(rs.getObject("updated_at", OffsetDateTime.class)));

    private final JdbcTemplate jdbc;

    public ChipRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public WaterChip insert(long ownerId, ChipModel model, String settlement,
                            PurificationMode purificationMode, String recoveryKey) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO water_chips (owner_id, model, settlement, purification_mode, recovery_key,"
                            + " status) VALUES (?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, ownerId);
            ps.setString(2, model.name());
            ps.setString(3, settlement);
            ps.setString(4, purificationMode.name());
            ps.setString(5, recoveryKey);
            ps.setString(6, ChipStatus.WAREHOUSE.name());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("chip insert did not return an id");
        }
        long id = key.longValue();
        String serial = "WC-" + String.format("%06d", id);
        jdbc.update("UPDATE water_chips SET serial = ? WHERE id = ?", serial, id);
        return findById(id).orElseThrow();
    }

    public Optional<WaterChip> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM water_chips WHERE id = ?", MAPPER, id)
                .stream().findFirst();
    }

    public List<WaterChip> findByOwner(long ownerId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM water_chips WHERE owner_id = ?"
                + " ORDER BY created_at DESC, id DESC LIMIT 100", MAPPER, ownerId);
    }

    public List<WaterChip> findByStation(long stationId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM water_chips WHERE station_id = ?"
                + " ORDER BY created_at DESC, id DESC LIMIT 100", MAPPER, stationId);
    }

    public void updateProfile(long id, String settlement, PurificationMode purificationMode) {
        jdbc.update("UPDATE water_chips SET settlement = ?, purification_mode = ?, updated_at = ? WHERE id = ?",
                settlement, purificationMode.name(), Times.now(), id);
    }

    public void updateFirmware(long id, long firmwareId) {
        jdbc.update("UPDATE water_chips SET firmware_id = ?, updated_at = ? WHERE id = ?",
                firmwareId, Times.now(), id);
    }

    public void updateStationAndStatus(long id, long stationId, ChipStatus status) {
        jdbc.update("UPDATE water_chips SET station_id = ?, status = ?, updated_at = ? WHERE id = ?",
                stationId, status.name(), Times.now(), id);
    }

    public void updateStatus(long id, ChipStatus status) {
        jdbc.update("UPDATE water_chips SET status = ?, updated_at = ? WHERE id = ?",
                status.name(), Times.now(), id);
    }
}
