package ctf.waterchip.telemetry.api;

public record DiagnoseResponse(
        int qualityIndex,
        int filterWearPercent,
        String status,
        String failureRisk,
        String recommendedMode,
        String diagnostic
) {
}
