package ctf.waterchip.chip;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import ctf.waterchip.chip.dto.AssignFirmwareRequest;
import ctf.waterchip.chip.dto.ChipViews;
import ctf.waterchip.chip.dto.CreateChipRequest;
import ctf.waterchip.chip.dto.InstallChipRequest;
import ctf.waterchip.chip.dto.UpdateChipRequest;
import ctf.waterchip.common.AccessService;
import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import ctf.waterchip.firmware.Firmware;
import ctf.waterchip.firmware.FirmwareService;
import ctf.waterchip.operator.Operator;
import ctf.waterchip.station.Station;
import ctf.waterchip.station.StationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChipService {

    private static final String CHIP_NOT_FOUND_MESSAGE = "Water chip was not found";
    private static final Set<ChipStatus> FIRMWARE_ASSIGNABLE_STATES = EnumSet.of(
            ChipStatus.WAREHOUSE, ChipStatus.INSTALLED, ChipStatus.MAINTENANCE);
    private static final Set<ChipStatus> ACTIVATABLE_STATES = EnumSet.of(
            ChipStatus.INSTALLED, ChipStatus.MAINTENANCE);

    private final ChipRepository chips;
    private final StationRepository stations;
    private final FirmwareService firmwareService;
    private final ChipViewMapper viewMapper;
    private final AccessService access;

    public ChipService(ChipRepository chips, StationRepository stations,
                       FirmwareService firmwareService, ChipViewMapper viewMapper, AccessService access) {
        this.chips = chips;
        this.stations = stations;
        this.firmwareService = firmwareService;
        this.viewMapper = viewMapper;
        this.access = access;
    }

    @Transactional
    public ChipViews.Maintenance create(Operator operator, CreateChipRequest request) {
        WaterChip chip = chips.insert(operator.id(), request.model(), request.settlement(),
                request.purificationMode(), request.recoveryKey());
        return viewMapper.toMaintenance(chip);
    }

    public List<ChipViews.Summary> listOwn(Operator operator) {
        return chips.findByOwner(operator.id()).stream().map(viewMapper::toSummary).toList();
    }

    public ChipViews.Summary summaryView(long chipId) {
        return viewMapper.toSummary(loadChip(chipId));
    }

    public ChipViews.Technical technicalView(long chipId) {
        return viewMapper.toTechnical(loadChip(chipId));
    }

    public ChipViews.Maintenance maintenanceView(long chipId, Operator operator) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        return viewMapper.toMaintenance(chip);
    }

    @Transactional
    public ChipViews.Technical patch(long chipId, Operator operator, UpdateChipRequest request) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        requireNotDecommissioned(chip);
        chips.updateProfile(chipId,
                request.settlement() != null ? request.settlement() : chip.settlement(),
                request.purificationMode() != null ? request.purificationMode() : chip.purificationMode());
        return viewMapper.toTechnical(loadChip(chipId));
    }

    @Transactional
    public ChipViews.Technical assignFirmware(long chipId, Operator operator,
                                              AssignFirmwareRequest request) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        if (!FIRMWARE_ASSIGNABLE_STATES.contains(chip.status())) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Firmware cannot be assigned in state " + chip.status());
        }
        Firmware firmware = firmwareService.loadFirmware(request.firmwareId());
        if (!firmware.compatibleModel().equals(chip.model().name())) {
            throw ApiException.conflict(ErrorCodes.INCOMPATIBLE_FIRMWARE,
                    "Firmware is not compatible with the chip model");
        }
        chips.updateFirmware(chipId, firmware.id());
        return viewMapper.toTechnical(loadChip(chipId));
    }

    @Transactional
    public ChipViews.Technical install(long chipId, Operator operator, InstallChipRequest request) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        if (chip.status() != ChipStatus.WAREHOUSE) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Only a chip in WAREHOUSE state can be installed");
        }
        if (chip.firmwareId() == null) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Firmware must be assigned before installation");
        }
        Station station = stations.findById(request.stationId())
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.STATION_NOT_FOUND,
                        "Station was not found"));
        if (station.ownerId() != operator.id()) {
            throw ApiException.forbidden("Station belongs to another operator");
        }
        chips.updateStationAndStatus(chipId, station.id(), ChipStatus.INSTALLED);
        return viewMapper.toTechnical(loadChip(chipId));
    }

    @Transactional
    public ChipViews.Technical activate(long chipId, Operator operator) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        if (!ACTIVATABLE_STATES.contains(chip.status())) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Only an installed or maintenance chip can be activated");
        }
        if (chip.firmwareId() == null) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Firmware must be assigned before activation");
        }
        Firmware firmware = firmwareService.loadFirmware(chip.firmwareId());
        if (!firmware.modes().contains(chip.purificationMode().name())) {
            throw ApiException.conflict(ErrorCodes.INCOMPATIBLE_FIRMWARE,
                    "Assigned firmware does not support the chip purification mode");
        }
        chips.updateStatus(chipId, ChipStatus.ACTIVE);
        return viewMapper.toTechnical(loadChip(chipId));
    }

    @Transactional
    public ChipViews.Technical toMaintenance(long chipId, Operator operator) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        if (chip.status() != ChipStatus.ACTIVE) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Only an active chip can be moved to maintenance");
        }
        chips.updateStatus(chipId, ChipStatus.MAINTENANCE);
        return viewMapper.toTechnical(loadChip(chipId));
    }

    @Transactional
    public ChipViews.Technical decommission(long chipId, Operator operator) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        if (chip.status() == ChipStatus.DECOMMISSIONED) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Chip is already decommissioned");
        }
        chips.updateStatus(chipId, ChipStatus.DECOMMISSIONED);
        return viewMapper.toTechnical(loadChip(chipId));
    }

    private WaterChip loadChip(long chipId) {
        return chips.findById(chipId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.CHIP_NOT_FOUND, CHIP_NOT_FOUND_MESSAGE));
    }

    private WaterChip loadOwnedChip(long chipId, Operator operator) {
        WaterChip chip = loadChip(chipId);
        access.requireOwnership(chip.ownerId(), operator, ErrorCodes.CHIP_NOT_FOUND, CHIP_NOT_FOUND_MESSAGE);
        return chip;
    }

    private void requireNotDecommissioned(WaterChip chip) {
        if (chip.status() == ChipStatus.DECOMMISSIONED) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "A decommissioned chip is read-only");
        }
    }
}
