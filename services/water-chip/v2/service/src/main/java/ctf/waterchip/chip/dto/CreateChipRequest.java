package ctf.waterchip.chip.dto;

import ctf.waterchip.chip.ChipModel;
import ctf.waterchip.chip.PurificationMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateChipRequest(
        @NotNull ChipModel model,
        @NotBlank @Size(max = 80) String settlement,
        @NotNull PurificationMode purificationMode,
        @NotBlank @Size(max = 256) String recoveryKey
) {
}
