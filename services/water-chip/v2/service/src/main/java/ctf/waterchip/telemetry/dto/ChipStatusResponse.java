package ctf.waterchip.telemetry.dto;

import java.time.OffsetDateTime;

public record ChipStatusResponse(
        long chipId,
        String chipStatus,
        LatestSample latestSample,
        Evaluation evaluation,
        int openIncidents
) {

    public record LatestSample(
            long id,
            double ph,
            double turbidity,
            double radiation,
            double temperature,
            String comment,
            OffsetDateTime measuredAt
    ) {
    }

    public record Evaluation(
            int qualityIndex,
            int filterWearPercent,
            String status,
            String failureRisk,
            String recommendedMode
    ) {
    }
}
