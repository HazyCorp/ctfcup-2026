package ctf.waterchip.chip.dto;

import jakarta.validation.constraints.NotNull;

public record InstallChipRequest(@NotNull Long stationId) {
}
