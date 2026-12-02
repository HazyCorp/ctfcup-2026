package ctf.waterchip.station.dto;

import java.time.OffsetDateTime;
import java.util.List;

import ctf.waterchip.common.OwnerDto;

public record StationCardResponse(
        long id,
        String name,
        String region,
        String intakeType,
        long reservoirCapacityLiters,
        OwnerDto owner,
        List<ChipOnStation> chips,
        OffsetDateTime createdAt
) {

    public record ChipOnStation(long id, String serial, String model, String status) {
    }
}
