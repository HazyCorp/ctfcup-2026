package ctf.waterchip.station;

import java.util.List;

import ctf.waterchip.chip.ChipRepository;
import ctf.waterchip.common.AccessService;
import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import ctf.waterchip.common.OwnerDto;
import ctf.waterchip.operator.Operator;
import ctf.waterchip.operator.OperatorRepository;
import ctf.waterchip.station.dto.CreateStationRequest;
import ctf.waterchip.station.dto.PatchStationRequest;
import ctf.waterchip.station.dto.StationCardResponse;
import ctf.waterchip.station.dto.StationResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationService {

    private static final String STATION_NOT_FOUND_MESSAGE = "Station was not found";

    private final StationRepository stations;
    private final OperatorRepository operators;
    private final ChipRepository chips;
    private final AccessService access;

    public StationService(StationRepository stations, OperatorRepository operators,
                          ChipRepository chips, AccessService access) {
        this.stations = stations;
        this.operators = operators;
        this.chips = chips;
        this.access = access;
    }

    @Transactional
    public StationResponse create(Operator operator, CreateStationRequest request) {
        Station station = stations.insert(operator.id(), request.name(), request.region(),
                request.intakeType(), request.reservoirCapacityLiters());
        return StationResponse.from(station, ownerDto(station.ownerId()));
    }

    public List<StationResponse> list() {
        return stations.findAll().stream()
                .map(station -> StationResponse.from(station, ownerDto(station.ownerId())))
                .toList();
    }

    public StationCardResponse card(long stationId) {
        Station station = loadStation(stationId);
        List<StationCardResponse.ChipOnStation> chipList = chips.findByStation(stationId).stream()
                .map(chip -> new StationCardResponse.ChipOnStation(
                        chip.id(), chip.serial(), chip.model().name(), chip.status().name()))
                .toList();
        return new StationCardResponse(station.id(), station.name(), station.region(),
                station.intakeType().name(), station.reservoirCapacityLiters(),
                ownerDto(station.ownerId()), chipList, station.createdAt());
    }

    @Transactional
    public StationResponse patch(long stationId, Operator operator, PatchStationRequest request) {
        Station station = loadStation(stationId);
        access.requireOwnership(station.ownerId(), operator,
                ErrorCodes.STATION_NOT_FOUND, STATION_NOT_FOUND_MESSAGE);
        stations.update(stationId,
                request.name() != null ? request.name() : station.name(),
                request.region() != null ? request.region() : station.region(),
                request.reservoirCapacityLiters() != null
                        ? request.reservoirCapacityLiters() : station.reservoirCapacityLiters());
        Station updated = loadStation(stationId);
        return StationResponse.from(updated, ownerDto(updated.ownerId()));
    }

    private Station loadStation(long stationId) {
        return stations.findById(stationId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.STATION_NOT_FOUND, STATION_NOT_FOUND_MESSAGE));
    }

    private OwnerDto ownerDto(long ownerId) {
        return operators.findById(ownerId)
                .map(owner -> new OwnerDto(owner.id(), owner.callsign()))
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.OPERATOR_NOT_FOUND, "Operator was not found"));
    }
}
