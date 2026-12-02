package ctf.waterchip.station;

import java.time.OffsetDateTime;

public record Station(
        long id,
        long ownerId,
        String name,
        String region,
        IntakeType intakeType,
        long reservoirCapacityLiters,
        OffsetDateTime createdAt
) {
}
