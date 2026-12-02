package ctf.waterchip.incident;

import java.time.OffsetDateTime;

public record Incident(
        long id,
        long chipId,
        Long reportId,
        long ownerId,
        IncidentType type,
        IncidentStatus status,
        String comment,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        OffsetDateTime resolvedAt
) {
}
