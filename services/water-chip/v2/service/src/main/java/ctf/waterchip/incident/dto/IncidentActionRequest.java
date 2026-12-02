package ctf.waterchip.incident.dto;

import jakarta.validation.constraints.Size;

public record IncidentActionRequest(
        @Size(max = 512) String comment
) {
}
