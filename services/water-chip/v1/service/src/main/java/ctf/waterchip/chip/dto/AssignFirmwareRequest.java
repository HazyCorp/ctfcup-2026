package ctf.waterchip.chip.dto;

import jakarta.validation.constraints.NotNull;

public record AssignFirmwareRequest(@NotNull Long firmwareId) {
}
