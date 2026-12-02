package ctf.waterchip.diagnostic;

import java.time.OffsetDateTime;

public record DiagnosticReport(
        long id,
        long chipId,
        long ownerId,
        double ph,
        double turbidity,
        double radiation,
        double temperature,
        int qualityIndex,
        int filterWearPercent,
        String status,
        String failureRisk,
        String recommendedMode,
        String diagnostic,
        OffsetDateTime createdAt
) {
}
