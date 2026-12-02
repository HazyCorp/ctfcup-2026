package ctf.waterchip.diagnostic;

import com.fasterxml.jackson.databind.JsonNode;
import ctf.waterchip.ApiTestSupport;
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

class DiagnosticsApiTest extends ApiTestSupport {

    @MockitoBean
    private TelemetryClient telemetryClient;

    @BeforeEach
    void stubTelemetry() {
        when(telemetryClient.isUp()).thenReturn(true);
        when(telemetryClient.diagnose(any())).thenReturn(new TelemetryClient.TelemetryDiagnosis(
                52, 69, "CONTAMINATED", "MEDIUM", "REVERSE_OSMOSIS",
                "Elevated turbidity; reverse osmosis recommended"));
    }

    @Test
    void runDiagnosticsStoresReportAndCreatesIncident() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "REVERSE_OSMOSIS", "k");

        String body = mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":8.4,\"radiation\":0.04,\"temperature\":18.2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.report.chipId").value(chipId))
                .andExpect(jsonPath("$.report.qualityIndex").value(52))
                .andExpect(jsonPath("$.report.filterWearPercent").value(69))
                .andExpect(jsonPath("$.report.status").value("CONTAMINATED"))
                .andExpect(jsonPath("$.report.failureRisk").value("MEDIUM"))
                .andExpect(jsonPath("$.report.recommendedMode").value("REVERSE_OSMOSIS"))
                .andExpect(jsonPath("$.incident.type").value("CONTAMINATION"))
                .andExpect(jsonPath("$.incident.status").value("OPEN"))
                .andReturn().getResponse().getContentAsString();

        JsonNode response = objectMapper.readTree(body);
        long reportId = response.get("report").get("id").asLong();
        long incidentId = response.get("incident").get("id").asLong();
        assertThat(response.get("incident").get("reportId").asLong()).isEqualTo(reportId);

        JsonNode history = getJson(operator.token(), "/api/chips/" + chipId + "/diagnostics");
        assertThat(history).hasSize(1);
        assertThat(history.get(0).get("id").asLong()).isEqualTo(reportId);

        mvc.perform(get("/api/diagnostics/" + reportId)
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qualityIndex").value(52));

        JsonNode technical = getJson(operator.token(), "/api/chips/" + chipId + "?view=technical");
        assertThat(technical.get("lastDiagnosticStatus").asText()).isEqualTo("CONTAMINATED");
        assertThat(technical.get("lastQualityIndex").asInt()).isEqualTo(52);

        JsonNode incidents = getJson(operator.token(), "/api/incidents?status=OPEN");
        assertThat(incidents.toString()).contains("\"id\":" + incidentId);
    }

    @Test
    void normalReadingCreatesNoIncident() throws Exception {
        when(telemetryClient.diagnose(any())).thenReturn(new TelemetryClient.TelemetryDiagnosis(
                97, 5, "NORMAL", "LOW", "CHARCOAL", "All parameters within normal operating ranges"));
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "MOLE_8", "CHARCOAL", "k");

        mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":0.5,\"radiation\":0.01,\"temperature\":20.0}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.report.status").value("NORMAL"))
                .andExpect(jsonPath("$.incident").isEmpty());
    }

    @Test
    void diagnosticsRequireActiveOrMaintenanceState() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createChip(operator.token(), "AQUAPUR_13", "CHARCOAL", "k");

        mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":1.0,\"radiation\":0.01,\"temperature\":20.0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CHIP_STATE"));
    }

    @Test
    void sampleRangesAreValidated() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "CHARCOAL", "k");

        mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":15.0,\"turbidity\":1.0,\"radiation\":0.01,\"temperature\":20.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":1.0,\"radiation\":0.01}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void telemetryOutageMapsTo503() throws Exception {
        when(telemetryClient.diagnose(any())).thenThrow(
                ctf.waterchip.common.ApiException.serviceUnavailable(
                        ctf.waterchip.common.ErrorCodes.TELEMETRY_UNAVAILABLE,
                        "Telemetry service is unavailable"));
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "CHARCOAL", "k");

        mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":1.0,\"radiation\":0.01,\"temperature\":20.0}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("TELEMETRY_UNAVAILABLE"));
    }

    @Test
    void reportIsHiddenFromStrangers() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long chipId = createActiveChip(owner.token(), "AQUAPUR_13", "CHARCOAL", "k");

        String body = mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":8.4,\"radiation\":0.04,\"temperature\":18.2}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long reportId = objectMapper.readTree(body).get("report").get("id").asLong();

        mvc.perform(get("/api/diagnostics/" + reportId)
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("REPORT_NOT_FOUND"));

        mvc.perform(get("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound());
    }
}
