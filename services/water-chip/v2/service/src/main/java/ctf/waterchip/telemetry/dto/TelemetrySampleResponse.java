package ctf.waterchip.telemetry.dto;

import java.time.OffsetDateTime;

import ctf.waterchip.telemetry.TelemetrySample;

public record TelemetrySampleResponse(
        long id,
        long chipId,
        double ph,
        double turbidity,
        double radiation,
        double temperature,
        String comment,
        OffsetDateTime measuredAt,
        OffsetDateTime createdAt
) {

    public static TelemetrySampleResponse from(TelemetrySample sample) {
        return new TelemetrySampleResponse(sample.id(), sample.chipId(), sample.ph(),
                sample.turbidity(), sample.radiation(), sample.temperature(), sample.comment(),
                sample.measuredAt(), sample.createdAt());
    }
}
