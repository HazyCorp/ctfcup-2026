package ctf.waterchip.regional.dto;

import jakarta.validation.constraints.NotNull;

public record CreateRegionalReportRequest(
        @NotNull Long stationId
) {
}
