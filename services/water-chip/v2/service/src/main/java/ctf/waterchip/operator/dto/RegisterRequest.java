package ctf.waterchip.operator.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Pattern(regexp = "^[A-Za-z0-9_]{3,32}$",
                message = "callsign must be 3-32 characters of [A-Za-z0-9_]") String callsign,
        @NotBlank @Size(min = 8, max = 128) String password
) {
}
