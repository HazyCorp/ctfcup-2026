package ctf.waterchip.regional;

import java.time.OffsetDateTime;

public record RegionalReport(
        long id,
        long ownerId,
        long sourceStationId,
        String region,
        OffsetDateTime createdAt
) {
}
