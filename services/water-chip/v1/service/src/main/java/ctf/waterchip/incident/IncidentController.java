package ctf.waterchip.incident;

import java.util.List;

import ctf.waterchip.incident.dto.IncidentActionRequest;
import ctf.waterchip.incident.dto.IncidentResponse;
import ctf.waterchip.operator.CurrentOperator;
import ctf.waterchip.operator.Operator;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

    private final IncidentService incidentService;

    public IncidentController(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    @GetMapping
    public List<IncidentResponse> list(@CurrentOperator Operator operator,
                                       @RequestParam(required = false) String status) {
        return incidentService.list(operator, status);
    }

    @PostMapping("/{incidentId}/acknowledge")
    public IncidentResponse acknowledge(@CurrentOperator Operator operator,
                                        @PathVariable long incidentId,
                                        @Valid @RequestBody(required = false) IncidentActionRequest request) {
        return incidentService.acknowledge(incidentId, operator,
                request != null ? request.comment() : null);
    }

    @PostMapping("/{incidentId}/resolve")
    public IncidentResponse resolve(@CurrentOperator Operator operator,
                                    @PathVariable long incidentId,
                                    @Valid @RequestBody(required = false) IncidentActionRequest request) {
        return incidentService.resolve(incidentId, operator,
                request != null ? request.comment() : null);
    }
}
