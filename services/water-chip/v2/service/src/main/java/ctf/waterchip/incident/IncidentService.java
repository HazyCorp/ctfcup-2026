package ctf.waterchip.incident;

import java.util.List;

import ctf.waterchip.common.AccessService;
import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import ctf.waterchip.common.Times;
import ctf.waterchip.incident.dto.IncidentResponse;
import ctf.waterchip.operator.Operator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IncidentService {

    private static final String INCIDENT_NOT_FOUND_MESSAGE = "Incident was not found";

    private final IncidentRepository incidents;
    private final AccessService access;

    public IncidentService(IncidentRepository incidents, AccessService access) {
        this.incidents = incidents;
        this.access = access;
    }

    public List<IncidentResponse> list(Operator operator, String status) {
        IncidentStatus filter = null;
        if (status != null) {
            try {
                filter = IncidentStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("Unknown status: " + status);
            }
        }
        return incidents.findByOwner(operator.id(), filter).stream()
                .map(IncidentResponse::from)
                .toList();
    }

    @Transactional
    public IncidentResponse acknowledge(long incidentId, Operator operator, String comment) {
        Incident incident = loadOwnedIncident(incidentId, operator);
        if (incident.status() != IncidentStatus.OPEN) {
            throw ApiException.conflict(ErrorCodes.INVALID_INCIDENT_STATE,
                    "Only an open incident can be acknowledged");
        }
        incidents.updateState(incidentId, IncidentStatus.ACKNOWLEDGED,
                comment != null ? comment : incident.comment(), null);
        return IncidentResponse.from(loadIncident(incidentId));
    }

    @Transactional
    public IncidentResponse resolve(long incidentId, Operator operator, String comment) {
        Incident incident = loadOwnedIncident(incidentId, operator);
        if (incident.status() == IncidentStatus.RESOLVED) {
            throw ApiException.conflict(ErrorCodes.INVALID_INCIDENT_STATE,
                    "Incident is already resolved");
        }
        incidents.updateState(incidentId, IncidentStatus.RESOLVED,
                comment != null ? comment : incident.comment(), Times.now());
        return IncidentResponse.from(loadIncident(incidentId));
    }

    private Incident loadIncident(long incidentId) {
        return incidents.findById(incidentId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.INCIDENT_NOT_FOUND,
                        INCIDENT_NOT_FOUND_MESSAGE));
    }

    private Incident loadOwnedIncident(long incidentId, Operator operator) {
        Incident incident = loadIncident(incidentId);
        access.requireOwnership(incident.ownerId(), operator,
                ErrorCodes.INCIDENT_NOT_FOUND, INCIDENT_NOT_FOUND_MESSAGE);
        return incident;
    }
}
