package ctf.waterchip.telemetry.diagnostic;

public record DiagnosticResult(
        int qualityIndex,
        int filterWearPercent,
        String status,
        String failureRisk,
        String recommendedMode,
        String diagnostic
) {
}
