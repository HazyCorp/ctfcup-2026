package ctf.waterchip.operator;

import java.time.OffsetDateTime;

public record Operator(
        long id,
        String callsign,
        String callsignNormalized,
        String passwordHash,
        OffsetDateTime createdAt
) {
}
