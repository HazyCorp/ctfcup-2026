package ctf.waterchip.telemetry.dto;

import java.util.List;

public record TelemetrySamplesResponse(List<TelemetrySampleResponse> samples) {
}
