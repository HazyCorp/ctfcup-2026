package ctf.waterchip.operator;

import java.time.OffsetDateTime;

public record Session(
        String tokenHash,
        long operatorId,
        OffsetDateTime createdAt,
        OffsetDateTime expiresAt
) {
}
