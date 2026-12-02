package ctf.waterchip.telemetry.diagnostic;

import java.util.ArrayList;
import java.util.List;

import ctf.waterchip.telemetry.api.DiagnoseRequest;
import org.springframework.stereotype.Component;

@Component
public class DiagnosticEngine {

    public DiagnosticResult diagnose(DiagnoseRequest.ChipSnapshot chip, DiagnoseRequest.Sample sample) {
        double rawQuality = 100.0
                - Math.abs(sample.ph() - 7.0) * 15.0
                - sample.turbidity() * 5.0
                - sample.radiation() * 100.0
                - Math.max(0.0, sample.temperature() - 30.0) * 2.0;
        int qualityIndex = clamp((int) Math.round(rawQuality), 0, 100);

        String status = qualityIndex >= 75 ? "NORMAL" : qualityIndex >= 40 ? "CONTAMINATED" : "CRITICAL";
        int filterWearPercent = Math.min(100,
                (int) Math.round(sample.turbidity() * 8.0 + sample.radiation() * 50.0));
        String failureRisk = qualityIndex < 40 || sample.radiation() > 0.1 ? "HIGH"
                : qualityIndex < 75 || sample.turbidity() > 5.0 ? "MEDIUM" : "LOW";
        String recommendedMode = sample.radiation() > 0.05 ? "MULTI_STAGE"
                : sample.turbidity() > 5.0 ? "REVERSE_OSMOSIS" : chip.purificationMode();

        return new DiagnosticResult(qualityIndex, filterWearPercent, status, failureRisk,
                recommendedMode, buildMessage(sample, qualityIndex));
    }

    private String buildMessage(DiagnoseRequest.Sample sample, int qualityIndex) {
        List<String> parts = new ArrayList<>();
        if (sample.radiation() > 0.05) {
            parts.add("Elevated radiation; multi-stage purification recommended");
        }
        if (sample.turbidity() > 5.0) {
            parts.add("Elevated turbidity; reverse osmosis recommended");
        }
        if (sample.temperature() > 30.0) {
            parts.add("Elevated intake temperature; cooling recommended");
        }
        if (sample.ph() < 6.5 || sample.ph() > 8.5) {
            parts.add("pH outside the optimal range");
        }
        if (parts.isEmpty()) {
            if (qualityIndex >= 75) {
                return "All parameters within normal operating ranges";
            }
            parts.add("Water quality below target; filtration review recommended");
        }
        if (qualityIndex < 40) {
            parts.add("Critical water quality; immediate maintenance required");
        }
        return String.join("; ", parts);
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
