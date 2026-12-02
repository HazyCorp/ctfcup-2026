package ctf.waterchip.telemetry;

import java.time.OffsetDateTime;

public record TelemetrySample(
        long id,
        long chipId,
        long ownerId,
        double ph,
        double turbidity,
        double radiation,
        double temperature,
        String comment,
        OffsetDateTime measuredAt,
        OffsetDateTime createdAt
) {
}
