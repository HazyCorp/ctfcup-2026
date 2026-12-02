package ctf.waterchip.operator.dto;

import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @NotBlank String callsign,
        @NotBlank String password
) {
}
