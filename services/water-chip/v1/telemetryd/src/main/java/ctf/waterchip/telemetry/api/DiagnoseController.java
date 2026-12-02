package ctf.waterchip.telemetry.api;

import java.util.Map;

import ctf.waterchip.telemetry.diagnostic.DiagnosticEngine;
import ctf.waterchip.telemetry.diagnostic.DiagnosticResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DiagnoseController {

    private final DiagnosticEngine engine;

    public DiagnoseController(DiagnosticEngine engine) {
        this.engine = engine;
    }

    @GetMapping("/internal/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    @PostMapping("/internal/diagnose")
    public DiagnoseResponse diagnose(@Valid @RequestBody DiagnoseRequest request) {
        DiagnosticResult result = engine.diagnose(request.chip(), request.sample());
        return new DiagnoseResponse(
                result.qualityIndex(),
                result.filterWearPercent(),
                result.status(),
                result.failureRisk(),
                result.recommendedMode(),
                result.diagnostic());
    }
}
