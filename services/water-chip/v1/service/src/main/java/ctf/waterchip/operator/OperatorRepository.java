package ctf.waterchip.operator;

import java.sql.PreparedStatement;
import java.time.OffsetDateTime;
import java.util.Optional;

import ctf.waterchip.common.Times;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class OperatorRepository {

    private static final String COLUMNS = "id, callsign, callsign_normalized, password_hash, created_at";

    private static final RowMapper<Operator> MAPPER = (rs, rowNum) -> new Operator(
            rs.getLong("id"),
            rs.getString("callsign"),
            rs.getString("callsign_normalized"),
            rs.getString("password_hash"),
            Times.utc(rs.getObject("created_at", OffsetDateTime.class)));

    private final JdbcTemplate jdbc;

    public OperatorRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Operator insert(String callsign, String callsignNormalized, String passwordHash) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO operators (callsign, callsign_normalized, password_hash) VALUES (?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, callsign);
            ps.setString(2, callsignNormalized);
            ps.setString(3, passwordHash);
            return ps;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) {
            throw new IllegalStateException("operator insert did not return an id");
        }
        return findById(id.longValue()).orElseThrow();
    }

    public Optional<Operator> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM operators WHERE id = ?", MAPPER, id)
                .stream().findFirst();
    }

    public Optional<Operator> findByNormalizedCallsign(String callsignNormalized) {
        return jdbc.query("SELECT " + COLUMNS + " FROM operators WHERE callsign_normalized = ?",
                MAPPER, callsignNormalized).stream().findFirst();
    }
}
