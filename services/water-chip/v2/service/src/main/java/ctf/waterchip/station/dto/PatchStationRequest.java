package ctf.waterchip.station.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record PatchStationRequest(
        @Size(min = 1, max = 80) String name,
        @Size(min = 1, max = 512) String region,
        @Min(1) @Max(1_000_000_000L) Long reservoirCapacityLiters
) {
}
