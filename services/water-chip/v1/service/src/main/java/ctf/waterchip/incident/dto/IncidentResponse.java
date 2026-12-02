package ctf.waterchip.incident.dto;

import java.time.OffsetDateTime;

import ctf.waterchip.incident.Incident;

public record IncidentResponse(
        long id,
        long chipId,
        Long reportId,
        String type,
        String status,
        String comment,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        OffsetDateTime resolvedAt
) {

    public static IncidentResponse from(Incident incident) {
        return new IncidentResponse(incident.id(), incident.chipId(), incident.reportId(),
                incident.type().name(), incident.status().name(), incident.comment(),
                incident.createdAt(), incident.updatedAt(), incident.resolvedAt());
    }
}
