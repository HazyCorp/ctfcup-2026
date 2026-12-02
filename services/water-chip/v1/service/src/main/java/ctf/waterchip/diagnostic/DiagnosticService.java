package ctf.waterchip.diagnostic;

import java.util.List;

import ctf.waterchip.chip.ChipRepository;
import ctf.waterchip.chip.ChipStatus;
import ctf.waterchip.chip.WaterChip;
import ctf.waterchip.common.AccessService;
import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import ctf.waterchip.diagnostic.dto.ReportResponse;
import ctf.waterchip.diagnostic.dto.RunDiagnosticRequest;
import ctf.waterchip.firmware.FirmwareRepository;
import ctf.waterchip.incident.Incident;
import ctf.waterchip.incident.IncidentRepository;
import ctf.waterchip.incident.IncidentType;
import ctf.waterchip.operator.Operator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DiagnosticService {

    private static final String CHIP_NOT_FOUND_MESSAGE = "Water chip was not found";

    private final ChipRepository chips;
    private final FirmwareRepository firmware;
    private final DiagnosticReportRepository reports;
    private final IncidentRepository incidents;
    private final TelemetryClient telemetryClient;
    private final AccessService access;
    private final TransactionTemplate transactionTemplate;

    public DiagnosticService(ChipRepository chips, FirmwareRepository firmware,
                             DiagnosticReportRepository reports, IncidentRepository incidents,
                             TelemetryClient telemetryClient, AccessService access,
                             TransactionTemplate transactionTemplate) {
        this.chips = chips;
        this.firmware = firmware;
        this.reports = reports;
        this.incidents = incidents;
        this.telemetryClient = telemetryClient;
        this.access = access;
        this.transactionTemplate = transactionTemplate;
    }

    public DiagnosticRun run(long chipId, Operator operator, RunDiagnosticRequest request) {
        WaterChip chip = chips.findById(chipId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.CHIP_NOT_FOUND, CHIP_NOT_FOUND_MESSAGE));
        access.requireOwnership(chip.ownerId(), operator, ErrorCodes.CHIP_NOT_FOUND, CHIP_NOT_FOUND_MESSAGE);
        if (chip.status() != ChipStatus.ACTIVE && chip.status() != ChipStatus.MAINTENANCE) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Diagnostics can only run on an active or maintenance chip");
        }
        if (chip.firmwareId() == null) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Firmware must be assigned before diagnostics");
        }
        String firmwareVersion = firmware.findById(chip.firmwareId())
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.FIRMWARE_NOT_FOUND,
                        "Firmware was not found"))
                .version();

        TelemetryClient.TelemetryDiagnosis diagnosis = telemetryClient.diagnose(
                new TelemetryClient.DiagnoseRequest(
                        new TelemetryClient.DiagnoseRequest.ChipSnapshot(
                                chip.id(), chip.serial(), chip.model().name(), chip.settlement(),
                                chip.purificationMode().name(), firmwareVersion, chip.recoveryKey()),
                        new TelemetryClient.DiagnoseRequest.Sample(
                                request.ph(), request.turbidity(), request.radiation(),
                                request.temperature())));

        return transactionTemplate.execute(status -> persist(chip, request, diagnosis));
    }

    public List<ReportResponse> history(long chipId, Operator operator) {
        WaterChip chip = chips.findById(chipId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.CHIP_NOT_FOUND, CHIP_NOT_FOUND_MESSAGE));
        access.requireOwnership(chip.ownerId(), operator, ErrorCodes.CHIP_NOT_FOUND, CHIP_NOT_FOUND_MESSAGE);
        return reports.findByChip(chipId).stream().map(ReportResponse::from).toList();
    }

    public ReportResponse report(long reportId, Operator operator) {
        DiagnosticReport report = reports.findById(reportId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.REPORT_NOT_FOUND,
                        "Diagnostic report was not found"));
        access.requireOwnership(report.ownerId(), operator, ErrorCodes.REPORT_NOT_FOUND,
                "Diagnostic report was not found");
        return ReportResponse.from(report);
    }

    private DiagnosticRun persist(WaterChip chip, RunDiagnosticRequest request,
                                  TelemetryClient.TelemetryDiagnosis diagnosis) {
        DiagnosticReport report = reports.insert(chip.id(), chip.ownerId(), request.ph(),
                request.turbidity(), request.radiation(), request.temperature(),
                diagnosis.qualityIndex(), diagnosis.filterWearPercent(), diagnosis.status(),
                diagnosis.failureRisk(), diagnosis.recommendedMode(), diagnosis.diagnostic());
        Incident incident = null;
        if (diagnosis.qualityIndex() < 75 || request.turbidity() > 5.0
                || request.radiation() > 0.05 || request.temperature() > 30.0) {
            incident = incidents.insert(chip.id(), report.id(), chip.ownerId(),
                    incidentType(diagnosis, request));
        }
        return new DiagnosticRun(report, incident);
    }

    private IncidentType incidentType(TelemetryClient.TelemetryDiagnosis diagnosis,
                                      RunDiagnosticRequest request) {
        if (request.radiation() > 0.05) {
            return IncidentType.RADIATION;
        }
        if (request.temperature() > 30.0) {
            return IncidentType.OVERHEATING;
        }
        if (diagnosis.qualityIndex() < 75 || request.turbidity() > 5.0
                || request.ph() < 6.5 || request.ph() > 8.5) {
            return IncidentType.CONTAMINATION;
        }
        return IncidentType.FILTER_WEAR;
    }

    public record DiagnosticRun(DiagnosticReport report, Incident incident) {
    }
}
