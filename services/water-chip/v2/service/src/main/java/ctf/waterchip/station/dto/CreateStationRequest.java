package ctf.waterchip.station.dto;

import ctf.waterchip.station.IntakeType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateStationRequest(
        @NotBlank @Size(max = 80) String name,
        @NotBlank @Size(max = 512) String region,
        @NotNull IntakeType intakeType,
        @NotNull @Min(1) @Max(1_000_000_000L) Long reservoirCapacityLiters
) {
}
