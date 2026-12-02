package ctf.waterchip.station.dto;

import java.time.OffsetDateTime;

import ctf.waterchip.common.OwnerDto;
import ctf.waterchip.station.Station;

public record StationResponse(
        long id,
        String name,
        String region,
        String intakeType,
        long reservoirCapacityLiters,
        OwnerDto owner,
        OffsetDateTime createdAt
) {

    public static StationResponse from(Station station, OwnerDto owner) {
        return new StationResponse(station.id(), station.name(), station.region(),
                station.intakeType().name(), station.reservoirCapacityLiters(), owner, station.createdAt());
    }
}
