package ctf.waterchip.diagnostic;

import java.util.List;

import ctf.waterchip.diagnostic.dto.ReportResponse;
import ctf.waterchip.diagnostic.dto.RunDiagnosticRequest;
import ctf.waterchip.incident.dto.IncidentResponse;
import ctf.waterchip.operator.CurrentOperator;
import ctf.waterchip.operator.Operator;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DiagnosticController {

    private final DiagnosticService diagnosticService;

    public DiagnosticController(DiagnosticService diagnosticService) {
        this.diagnosticService = diagnosticService;
    }

    @PostMapping("/api/chips/{chipId}/diagnostics")
    public ResponseEntity<DiagnosticRunResponse> run(@CurrentOperator Operator operator,
                                                     @PathVariable long chipId,
                                                     @Valid @RequestBody RunDiagnosticRequest request) {
        DiagnosticService.DiagnosticRun run = diagnosticService.run(chipId, operator, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(new DiagnosticRunResponse(
                ReportResponse.from(run.report()),
                run.incident() != null ? IncidentResponse.from(run.incident()) : null));
    }

    @GetMapping("/api/chips/{chipId}/diagnostics")
    public List<ReportResponse> history(@CurrentOperator Operator operator, @PathVariable long chipId) {
        return diagnosticService.history(chipId, operator);
    }

    @GetMapping("/api/diagnostics/{reportId}")
    public ReportResponse report(@CurrentOperator Operator operator, @PathVariable long reportId) {
        return diagnosticService.report(reportId, operator);
    }

    public record DiagnosticRunResponse(ReportResponse report, IncidentResponse incident) {
    }
}
