package ctf.waterchip.telemetry;

import java.time.OffsetDateTime;

import ctf.waterchip.operator.CurrentOperator;
import ctf.waterchip.operator.Operator;
import ctf.waterchip.telemetry.dto.ChipStatusResponse;
import ctf.waterchip.telemetry.dto.SubmitTelemetryRequest;
import ctf.waterchip.telemetry.dto.TelemetrySampleResponse;
import ctf.waterchip.telemetry.dto.TelemetrySamplesResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
public class TelemetryController {

    private final TelemetryService telemetryService;

    public TelemetryController(TelemetryService telemetryService) {
        this.telemetryService = telemetryService;
    }

    @PostMapping("/api/chips/{chipId}/telemetry")
    public ResponseEntity<TelemetrySampleResponse> submit(
            @CurrentOperator Operator operator, @PathVariable long chipId,
            @Valid @RequestBody SubmitTelemetryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(telemetryService.submit(operator, chipId, request));
    }

    @GetMapping("/api/chips/{chipId}/telemetry")
    public TelemetrySamplesResponse history(
            @CurrentOperator Operator operator, @PathVariable long chipId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            OffsetDateTime to,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int limit) {
        return telemetryService.history(operator, chipId, from, to, limit);
    }

    @GetMapping("/api/chips/{chipId}/status")
    public ChipStatusResponse status(@CurrentOperator Operator operator, @PathVariable long chipId) {
        return telemetryService.status(operator, chipId);
    }

    @GetMapping("/api/telemetry/search")
    public TelemetrySamplesResponse search(
            @CurrentOperator Operator operator,
            @RequestParam @NotBlank @Size(max = 200) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            OffsetDateTime to,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int limit) {
        return telemetryService.search(operator, q, from, to, limit);
    }
}
