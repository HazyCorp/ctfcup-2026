package ctf.waterchip.chip.dto;

import ctf.waterchip.chip.PurificationMode;
import jakarta.validation.constraints.Size;

public record UpdateChipRequest(
        @Size(min = 1, max = 80) String settlement,
        PurificationMode purificationMode
) {
}
