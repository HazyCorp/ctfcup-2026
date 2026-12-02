package ctf.waterchip.chip;

import java.time.OffsetDateTime;

public record WaterChip(
        long id,
        String serial,
        long ownerId,
        Long stationId,
        Long firmwareId,
        ChipModel model,
        String settlement,
        PurificationMode purificationMode,
        String recoveryKey,
        ChipStatus status,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
