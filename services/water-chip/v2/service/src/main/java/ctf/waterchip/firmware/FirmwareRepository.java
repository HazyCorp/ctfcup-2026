package ctf.waterchip.firmware;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class FirmwareRepository {

    private static final String COLUMNS = "id, version, compatible_model, deprecated, release_notes";

    private static final RowMapper<Firmware> MAPPER = (rs, rowNum) -> new Firmware(
            rs.getLong("id"),
            rs.getString("version"),
            rs.getString("compatible_model"),
            rs.getBoolean("deprecated"),
            rs.getString("release_notes"),
            List.of());

    private final JdbcTemplate jdbc;

    public FirmwareRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Firmware> findAll(String model, String mode) {
        StringBuilder sql = new StringBuilder("SELECT DISTINCT f.id, f.version, f.compatible_model,"
                + " f.deprecated, f.release_notes FROM firmware f");
        List<Object> params = new ArrayList<>();
        if (mode != null) {
            sql.append(" JOIN firmware_modes fm ON fm.firmware_id = f.id AND fm.mode = ?");
            params.add(mode);
        }
        if (model != null) {
            sql.append(params.isEmpty() ? " WHERE" : " AND").append(" f.compatible_model = ?");
            params.add(model);
        }
        sql.append(" ORDER BY f.id");
        return jdbc.query(sql.toString(), MAPPER, params.toArray()).stream()
                .map(this::withModes)
                .toList();
    }

    public Optional<Firmware> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM firmware WHERE id = ?", MAPPER, id)
                .stream().findFirst().map(this::withModes);
    }

    private Firmware withModes(Firmware firmware) {
        List<String> modes = jdbc.query("SELECT mode FROM firmware_modes WHERE firmware_id = ? ORDER BY mode",
                (rs, rowNum) -> rs.getString("mode"), firmware.id());
        return new Firmware(firmware.id(), firmware.version(), firmware.compatibleModel(),
                firmware.deprecated(), firmware.releaseNotes(), modes);
    }
}
