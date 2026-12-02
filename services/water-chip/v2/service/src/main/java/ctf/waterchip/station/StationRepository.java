package ctf.waterchip.station;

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
public class StationRepository {

    private static final String COLUMNS =
            "id, owner_id, name, region, intake_type, reservoir_capacity_liters, created_at";

    private static final RowMapper<Station> MAPPER = (rs, rowNum) -> new Station(
            rs.getLong("id"),
            rs.getLong("owner_id"),
            rs.getString("name"),
            rs.getString("region"),
            IntakeType.valueOf(rs.getString("intake_type")),
            rs.getLong("reservoir_capacity_liters"),
            Times.utc(rs.getObject("created_at", OffsetDateTime.class)));

    private final JdbcTemplate jdbc;

    public StationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Station insert(long ownerId, String name, String region, IntakeType intakeType,
                          long reservoirCapacityLiters) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO stations (owner_id, name, region, intake_type, reservoir_capacity_liters)"
                            + " VALUES (?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, ownerId);
            ps.setString(2, name);
            ps.setString(3, region);
            ps.setString(4, intakeType.name());
            ps.setLong(5, reservoirCapacityLiters);
            return ps;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) {
            throw new IllegalStateException("station insert did not return an id");
        }
        return findById(id.longValue()).orElseThrow();
    }

    public Optional<Station> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM stations WHERE id = ?", MAPPER, id)
                .stream().findFirst();
    }

    public List<Station> findAll() {
        return jdbc.query("SELECT " + COLUMNS + " FROM stations ORDER BY created_at DESC, id DESC LIMIT 100",
                MAPPER);
    }

    public void update(long id, String name, String region, long reservoirCapacityLiters) {
        jdbc.update("UPDATE stations SET name = ?, region = ?, reservoir_capacity_liters = ? WHERE id = ?",
                name, region, reservoirCapacityLiters, id);
    }
}
