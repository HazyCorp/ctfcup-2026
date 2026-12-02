package ctf.waterchip.incident;

import com.fasterxml.jackson.databind.JsonNode;
import ctf.waterchip.ApiTestSupport;
import ctf.waterchip.diagnostic.TelemetryClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class IncidentApiTest extends ApiTestSupport {

    @MockitoBean
    private TelemetryClient telemetryClient;

    @BeforeEach
    void stubTelemetry() {
        when(telemetryClient.isUp()).thenReturn(true);
        when(telemetryClient.diagnose(any())).thenReturn(new TelemetryClient.TelemetryDiagnosis(
                20, 100, "CRITICAL", "HIGH", "MULTI_STAGE",
                "Elevated radiation; multi-stage purification recommended"));
    }

    private long createIncident(String token, long chipId) throws Exception {
        String body = mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":1.0,\"radiation\":0.2,\"temperature\":20.0}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.incident.type").value("RADIATION"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("incident").get("id").asLong();
    }

    @Test
    void acknowledgeAndResolveFlow() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "MULTI_STAGE", "k");
        long incidentId = createIncident(operator.token(), chipId);

        mvc.perform(post("/api/incidents/" + incidentId + "/acknowledge")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Filter crew dispatched\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.comment").value("Filter crew dispatched"));

        mvc.perform(post("/api/incidents/" + incidentId + "/acknowledge")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_INCIDENT_STATE"));

        mvc.perform(post("/api/incidents/" + incidentId + "/resolve")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Filter replaced\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty());

        mvc.perform(post("/api/incidents/" + incidentId + "/resolve")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_INCIDENT_STATE"));
    }

    @Test
    void resolveDirectlyFromOpen() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "MULTI_STAGE", "k");
        long incidentId = createIncident(operator.token(), chipId);

        mvc.perform(post("/api/incidents/" + incidentId + "/resolve")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"));
    }

    @Test
    void listWithStatusFilter() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "MULTI_STAGE", "k");
        long incidentId = createIncident(operator.token(), chipId);

        JsonNode open = getJson(operator.token(), "/api/incidents?status=OPEN");
        assertThat(open.toString()).contains("\"id\":" + incidentId);

        JsonNode resolved = getJson(operator.token(), "/api/incidents?status=RESOLVED");
        assertThat(resolved.toString()).doesNotContain("\"id\":" + incidentId + ",");

        mvc.perform(get("/api/incidents?status=BOGUS")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void foreignIncidentsAreHidden() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long chipId = createActiveChip(owner.token(), "AQUAPUR_13", "MULTI_STAGE", "k");
        long incidentId = createIncident(owner.token(), chipId);

        mvc.perform(post("/api/incidents/" + incidentId + "/acknowledge")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("INCIDENT_NOT_FOUND"));

        mvc.perform(post("/api/incidents/" + incidentId + "/resolve")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound());

        JsonNode strangerList = getJson(stranger.token(), "/api/incidents");
        assertThat(strangerList.toString()).doesNotContain("\"id\":" + incidentId + ",");
    }

    @Test
    void commentLengthIsLimited() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "MULTI_STAGE", "k");
        long incidentId = createIncident(operator.token(), chipId);

        String longComment = "x".repeat(600);
        mvc.perform(post("/api/incidents/" + incidentId + "/acknowledge")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"" + longComment + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }
}
