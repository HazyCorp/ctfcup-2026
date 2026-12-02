package ctf.waterchip.regional;

import ctf.waterchip.operator.CurrentOperator;
import ctf.waterchip.operator.Operator;
import ctf.waterchip.regional.dto.CreateRegionalReportRequest;
import ctf.waterchip.regional.dto.RegionalReportDtos;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports/regional")
public class RegionalReportController {

    private final RegionalReportService reportService;

    public RegionalReportController(RegionalReportService reportService) {
        this.reportService = reportService;
    }

    @PostMapping
    public ResponseEntity<RegionalReportDtos.FullReport> create(
            @CurrentOperator Operator operator,
            @Valid @RequestBody CreateRegionalReportRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(reportService.create(operator, request.stationId()));
    }

    @GetMapping
    public RegionalReportDtos.SummaryList list(@CurrentOperator Operator operator) {
        return reportService.list(operator);
    }

    @GetMapping("/{reportId}")
    public RegionalReportDtos.FullReport get(@CurrentOperator Operator operator,
                                             @PathVariable long reportId) {
        return reportService.get(operator, reportId);
    }
}
