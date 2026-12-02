package ctf.waterchip.telemetry.dto;

import java.time.OffsetDateTime;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record SubmitTelemetryRequest(
        @NotNull @DecimalMin("0.0") @DecimalMax("14.0") Double ph,
        @NotNull @DecimalMin("0.0") @DecimalMax("100.0") Double turbidity,
        @NotNull @DecimalMin("0.0") @DecimalMax("10.0") Double radiation,
        @NotNull @DecimalMin("-50.0") @DecimalMax("100.0") Double temperature,
        @NotBlank @Size(max = 512) String comment,
        @NotNull OffsetDateTime measuredAt
) {
}
