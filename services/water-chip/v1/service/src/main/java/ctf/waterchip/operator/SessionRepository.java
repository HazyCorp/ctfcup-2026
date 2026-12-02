package ctf.waterchip.operator;

import java.time.OffsetDateTime;
import java.util.Optional;

import ctf.waterchip.common.Times;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class SessionRepository {

    private static final String COLUMNS = "token_hash, operator_id, created_at, expires_at";

    private static final RowMapper<Session> MAPPER = (rs, rowNum) -> new Session(
            rs.getString("token_hash"),
            rs.getLong("operator_id"),
            Times.utc(rs.getObject("created_at", OffsetDateTime.class)),
            Times.utc(rs.getObject("expires_at", OffsetDateTime.class)));

    private final JdbcTemplate jdbc;

    public SessionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String tokenHash, long operatorId, OffsetDateTime expiresAt) {
        jdbc.update("INSERT INTO sessions (token_hash, operator_id, expires_at) VALUES (?, ?, ?)",
                tokenHash, operatorId, expiresAt);
    }

    public Optional<Session> findByTokenHash(String tokenHash) {
        return jdbc.query("SELECT " + COLUMNS + " FROM sessions WHERE token_hash = ?", MAPPER, tokenHash)
                .stream().findFirst();
    }

    public void deleteByTokenHash(String tokenHash) {
        jdbc.update("DELETE FROM sessions WHERE token_hash = ?", tokenHash);
    }
}
