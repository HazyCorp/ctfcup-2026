package ctf.waterchip.diagnostic.dto;

import java.time.OffsetDateTime;

import ctf.waterchip.diagnostic.DiagnosticReport;

public record ReportResponse(
        long id,
        long chipId,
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

    public static ReportResponse from(DiagnosticReport report) {
        return new ReportResponse(report.id(), report.chipId(), report.ph(), report.turbidity(),
                report.radiation(), report.temperature(), report.qualityIndex(), report.filterWearPercent(),
                report.status(), report.failureRisk(), report.recommendedMode(), report.diagnostic(),
                report.createdAt());
    }
}
