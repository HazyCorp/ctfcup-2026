package ctf.waterchip.chip;

import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import ctf.waterchip.common.OwnerDto;
import ctf.waterchip.diagnostic.DiagnosticReport;
import ctf.waterchip.diagnostic.DiagnosticReportRepository;
import ctf.waterchip.chip.dto.ChipViews;
import ctf.waterchip.firmware.Firmware;
import ctf.waterchip.firmware.FirmwareRepository;
import ctf.waterchip.operator.OperatorRepository;
import org.springframework.stereotype.Component;

@Component
public class ChipViewMapper {

    private final OperatorRepository operators;
    private final FirmwareRepository firmware;
    private final DiagnosticReportRepository reports;

    public ChipViewMapper(OperatorRepository operators, FirmwareRepository firmware,
                          DiagnosticReportRepository reports) {
        this.operators = operators;
        this.firmware = firmware;
        this.reports = reports;
    }

    public ChipViews.Summary toSummary(WaterChip chip) {
        return new ChipViews.Summary(chip.id(), chip.serial(), chip.model().name(),
                chip.status().name(), chip.stationId(), ownerDto(chip.ownerId()));
    }

    public ChipViews.Technical toTechnical(WaterChip chip) {
        ChipViews.FirmwareRef firmwareRef = firmwareRef(chip);
        DiagnosticReport lastReport = reports.findLatestByChip(chip.id()).orElse(null);
        return new ChipViews.Technical(chip.id(), chip.serial(), chip.model().name(),
                chip.status().name(), chip.stationId(), ownerDto(chip.ownerId()),
                chip.settlement(), chip.purificationMode().name(), firmwareRef,
                chip.createdAt(), chip.updatedAt(),
                lastReport != null ? lastReport.status() : null,
                lastReport != null ? lastReport.qualityIndex() : null);
    }

    public ChipViews.Maintenance toMaintenance(WaterChip chip) {
        ChipViews.Technical technical = toTechnical(chip);
        return new ChipViews.Maintenance(technical.id(), technical.serial(), technical.model(),
                technical.status(), technical.stationId(), technical.owner(), technical.settlement(),
                technical.purificationMode(), technical.firmware(), technical.createdAt(),
                technical.updatedAt(), technical.lastDiagnosticStatus(), technical.lastQualityIndex(),
                chip.recoveryKey());
    }

    private ChipViews.FirmwareRef firmwareRef(WaterChip chip) {
        if (chip.firmwareId() == null) {
            return null;
        }
        return firmware.findById(chip.firmwareId())
                .map(this::toRef)
                .orElse(null);
    }

    private ChipViews.FirmwareRef toRef(Firmware firmware) {
        return new ChipViews.FirmwareRef(firmware.id(), firmware.version(), firmware.compatibleModel());
    }

    private OwnerDto ownerDto(long ownerId) {
        return operators.findById(ownerId)
                .map(owner -> new OwnerDto(owner.id(), owner.callsign()))
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.OPERATOR_NOT_FOUND,
                        "Operator was not found"));
    }
}
