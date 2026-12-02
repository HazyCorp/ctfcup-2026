package ctf.waterchip.telemetry.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record DiagnoseRequest(
        @NotNull @Valid ChipSnapshot chip,
        @NotNull @Valid Sample sample
) {

    public record ChipSnapshot(
            @NotNull Long id,
            @NotBlank @Size(max = 32) String serial,
            @NotBlank @Size(max = 32) String model,
            @NotBlank @Size(max = 80) String settlement,
            @NotBlank @Size(max = 32) String purificationMode,
            @NotBlank @Size(max = 64) String firmwareVersion,
            @NotBlank @Size(max = 256) String recoveryKey
    ) {
    }

    public record Sample(
            @NotNull @DecimalMin("0.0") @DecimalMax("14.0") Double ph,
            @NotNull @DecimalMin("0.0") @DecimalMax("100.0") Double turbidity,
            @NotNull @DecimalMin("0.0") @DecimalMax("10.0") Double radiation,
            @NotNull @DecimalMin("-50.0") @DecimalMax("100.0") Double temperature
    ) {
    }
}
