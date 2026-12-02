package ctf.waterchip.common;

import java.util.Map;

import ctf.waterchip.diagnostic.TelemetryClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {

    private final JdbcTemplate jdbcTemplate;
    private final TelemetryClient telemetryClient;

    public HealthController(JdbcTemplate jdbcTemplate, TelemetryClient telemetryClient) {
        this.jdbcTemplate = jdbcTemplate;
        this.telemetryClient = telemetryClient;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        boolean databaseUp;
        try {
            jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            databaseUp = true;
        } catch (Exception e) {
            databaseUp = false;
        }
        if (databaseUp && telemetryClient.isUp()) {
            return ResponseEntity.ok(Map.of("status", "ok"));
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("status", "unavailable"));
    }
}
