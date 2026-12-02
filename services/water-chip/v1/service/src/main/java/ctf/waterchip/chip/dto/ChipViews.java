package ctf.waterchip.chip.dto;

import java.time.OffsetDateTime;

import ctf.waterchip.common.OwnerDto;

public final class ChipViews {

    private ChipViews() {
    }

    public record FirmwareRef(long id, String version, String compatibleModel) {
    }

    public record Summary(
            long id,
            String serial,
            String model,
            String status,
            Long stationId,
            OwnerDto owner
    ) {
    }

    public record Technical(
            long id,
            String serial,
            String model,
            String status,
            Long stationId,
            OwnerDto owner,
            String settlement,
            String purificationMode,
            FirmwareRef firmware,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            String lastDiagnosticStatus,
            Integer lastQualityIndex
    ) {
    }

    public record Maintenance(
            long id,
            String serial,
            String model,
            String status,
            Long stationId,
            OwnerDto owner,
            String settlement,
            String purificationMode,
            FirmwareRef firmware,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            String lastDiagnosticStatus,
            Integer lastQualityIndex,
            String recoveryKey
    ) {
    }
}
