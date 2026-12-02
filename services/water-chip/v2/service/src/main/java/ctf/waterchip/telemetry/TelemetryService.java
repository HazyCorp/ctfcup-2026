package ctf.waterchip.telemetry;

import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.Set;

import ctf.waterchip.chip.ChipRepository;
import ctf.waterchip.chip.ChipStatus;
import ctf.waterchip.chip.WaterChip;
import ctf.waterchip.common.AccessService;
import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import ctf.waterchip.diagnostic.TelemetryClient;
import ctf.waterchip.firmware.FirmwareRepository;
import ctf.waterchip.incident.IncidentRepository;
import ctf.waterchip.operator.Operator;
import ctf.waterchip.telemetry.dto.ChipStatusResponse;
import ctf.waterchip.telemetry.dto.SubmitTelemetryRequest;
import ctf.waterchip.telemetry.dto.TelemetrySampleResponse;
import ctf.waterchip.telemetry.dto.TelemetrySamplesResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TelemetryService {

    private static final String CHIP_NOT_FOUND_MESSAGE = "Water chip was not found";
    private static final Set<ChipStatus> TELEMETRY_STATES = EnumSet.of(
            ChipStatus.INSTALLED, ChipStatus.ACTIVE, ChipStatus.MAINTENANCE);

    private final ChipRepository chips;
    private final FirmwareRepository firmware;
    private final TelemetryRepository samples;
    private final IncidentRepository incidents;
    private final TelemetryClient telemetryClient;
    private final AccessService access;

    public TelemetryService(ChipRepository chips, FirmwareRepository firmware,
                            TelemetryRepository samples, IncidentRepository incidents,
                            TelemetryClient telemetryClient, AccessService access) {
        this.chips = chips;
        this.firmware = firmware;
        this.samples = samples;
        this.incidents = incidents;
        this.telemetryClient = telemetryClient;
        this.access = access;
    }

    @Transactional
    public TelemetrySampleResponse submit(Operator operator, long chipId,
                                          SubmitTelemetryRequest request) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        if (!TELEMETRY_STATES.contains(chip.status())) {
            throw ApiException.conflict(ErrorCodes.INVALID_CHIP_STATE,
                    "Telemetry can only be submitted for an installed, active or maintenance chip");
        }
        requireFinite(request.ph(), request.turbidity(), request.radiation(), request.temperature());
        TelemetrySample sample = samples.insert(chip.id(), chip.ownerId(), request.ph(),
                request.turbidity(), request.radiation(), request.temperature(),
                request.comment(), request.measuredAt());
        return TelemetrySampleResponse.from(sample);
    }

    public TelemetrySamplesResponse history(Operator operator, long chipId, OffsetDateTime from,
                                            OffsetDateTime to, int limit) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        requireValidRange(from, to);
        return new TelemetrySamplesResponse(
                samples.findByChip(chip.id(), from, to, limit).stream()
                        .map(TelemetrySampleResponse::from).toList());
    }

    public TelemetrySamplesResponse search(Operator operator, String query, OffsetDateTime from,
                                           OffsetDateTime to, int limit) {
        requireValidRange(from, to);
        return new TelemetrySamplesResponse(
                samples.searchByOwner(operator.id(), query, from, to, limit).stream()
                        .map(TelemetrySampleResponse::from).toList());
    }

    public ChipStatusResponse status(Operator operator, long chipId) {
        WaterChip chip = loadOwnedChip(chipId, operator);
        int openIncidents = incidents.countOpenByChip(chip.id());
        return samples.findLatestByChip(chip.id())
                .map(latest -> evaluate(chip, latest, openIncidents))
                .orElseGet(() -> new ChipStatusResponse(chip.id(), chip.status().name(),
                        null, null, openIncidents));
    }

    private ChipStatusResponse evaluate(WaterChip chip, TelemetrySample latest, int openIncidents) {
        String firmwareVersion = chip.firmwareId() == null ? null
                : firmware.findById(chip.firmwareId()).map(fw -> fw.version()).orElse(null);
        TelemetryClient.TelemetryDiagnosis diagnosis = telemetryClient.diagnose(
                new TelemetryClient.DiagnoseRequest(
                        new TelemetryClient.DiagnoseRequest.ChipSnapshot(
                                chip.id(), chip.serial(), chip.model().name(), chip.settlement(),
                                chip.purificationMode().name(), firmwareVersion, chip.recoveryKey()),
                        new TelemetryClient.DiagnoseRequest.Sample(
                                latest.ph(), latest.turbidity(), latest.radiation(),
                                latest.temperature())));
        return new ChipStatusResponse(chip.id(), chip.status().name(),
                new ChipStatusResponse.LatestSample(latest.id(), latest.ph(), latest.turbidity(),
                        latest.radiation(), latest.temperature(), latest.comment(),
                        latest.measuredAt()),
                new ChipStatusResponse.Evaluation(diagnosis.qualityIndex(),
                        diagnosis.filterWearPercent(), diagnosis.status(), diagnosis.failureRisk(),
                        diagnosis.recommendedMode()),
                openIncidents);
    }

    private WaterChip loadOwnedChip(long chipId, Operator operator) {
        WaterChip chip = chips.findById(chipId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.CHIP_NOT_FOUND,
                        CHIP_NOT_FOUND_MESSAGE));
        access.requireOwnership(chip.ownerId(), operator, ErrorCodes.CHIP_NOT_FOUND,
                CHIP_NOT_FOUND_MESSAGE);
        return chip;
    }

    private void requireValidRange(OffsetDateTime from, OffsetDateTime to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_TIME_RANGE,
                    "The 'from' timestamp must not be after the 'to' timestamp");
        }
    }

    private void requireFinite(double... values) {
        for (double value : values) {
            if (!Double.isFinite(value)) {
                throw ApiException.badRequest("Sample values must be finite numbers");
            }
        }
    }
}
