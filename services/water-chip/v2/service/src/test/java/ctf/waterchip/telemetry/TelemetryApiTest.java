package ctf.waterchip.telemetry;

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

class TelemetryApiTest extends ApiTestSupport {

    @MockitoBean
    private TelemetryClient telemetryClient;

    @BeforeEach
    void stubTelemetry() {
        when(telemetryClient.isUp()).thenReturn(true);
        when(telemetryClient.diagnose(any())).thenReturn(new TelemetryClient.TelemetryDiagnosis(
                54, 69, "CONTAMINATED", "MEDIUM", "REVERSE_OSMOSIS",
                "Elevated turbidity; reverse osmosis recommended"));
    }

    private JsonNode searchJson(String token, String q) throws Exception {
        var result = mvc.perform(get("/api/telemetry/search")
                        .queryParam("q", q)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private void submit(String token, long chipId, String comment, String measuredAt)
            throws Exception {
        submit(token, chipId, comment, measuredAt, 8.4);
    }

    private void submit(String token, long chipId, String comment, String measuredAt,
                        double turbidity) throws Exception {
        mvc.perform(post("/api/chips/" + chipId + "/telemetry")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.12,\"turbidity\":" + turbidity
                                + ",\"radiation\":0.04,\"temperature\":18.2,"
                                + "\"comment\":\"" + comment + "\","
                                + "\"measuredAt\":\"" + measuredAt + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.chipId").value(chipId))
                .andExpect(jsonPath("$.comment").value(comment))
                .andExpect(jsonPath("$.measuredAt").value(measuredAt));
    }

    @Test
    void submitStoresSampleWithoutPrivateFields() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "REVERSE_OSMOSIS", "key-1");

        String body = mvc.perform(post("/api/chips/" + chipId + "/telemetry")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.12,\"turbidity\":8.4,\"radiation\":0.04,"
                                + "\"temperature\":18.2,\"comment\":\"north pump inspection\","
                                + "\"measuredAt\":\"2026-12-02T12:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ph").value(7.12))
                .andExpect(jsonPath("$.turbidity").value(8.4))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("ownerId").doesNotContain("recoveryKey")
                .doesNotContain("key-1");
    }

    @Test
    void submitIsRejectedInWarehouseAndForStrangers() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long chipId = createChip(owner.token(), "AQUAPUR_13", "CHARCOAL", "k");

        mvc.perform(post("/api/chips/" + chipId + "/telemetry")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":1.0,\"radiation\":0.01,"
                                + "\"temperature\":20.0,\"comment\":\"c\","
                                + "\"measuredAt\":\"2026-12-02T12:00:00Z\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CHIP_STATE"));

        long activeChip = createActiveChip(owner.token(), "AQUAPUR_13", "CHARCOAL", "k");
        mvc.perform(post("/api/chips/" + activeChip + "/telemetry")
                        .header("Authorization", "Bearer " + stranger.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":1.0,\"radiation\":0.01,"
                                + "\"temperature\":20.0,\"comment\":\"c\","
                                + "\"measuredAt\":\"2026-12-02T12:00:00Z\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void historyIsOrderedAndSupportsTimeFilters() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "REVERSE_OSMOSIS", "k");
        submit(operator.token(), chipId, "first", "2026-12-01T08:00:00Z");
        submit(operator.token(), chipId, "second", "2026-12-01T12:00:00Z");
        submit(operator.token(), chipId, "third", "2026-12-01T16:00:00Z");

        JsonNode history = getJson(operator.token(), "/api/chips/" + chipId + "/telemetry");
        JsonNode samples = history.get("samples");
        assertThat(samples).hasSize(3);
        assertThat(samples.get(0).get("comment").asText()).isEqualTo("third");
        assertThat(samples.get(2).get("comment").asText()).isEqualTo("first");

        JsonNode ranged = getJson(operator.token(), "/api/chips/" + chipId + "/telemetry"
                + "?from=2026-12-01T10:00:00Z&to=2026-12-01T14:00:00Z");
        assertThat(ranged.get("samples")).hasSize(1);
        assertThat(ranged.get("samples").get(0).get("comment").asText()).isEqualTo("second");

        JsonNode limited = getJson(operator.token(),
                "/api/chips/" + chipId + "/telemetry?limit=2");
        assertThat(limited.get("samples")).hasSize(2);

        mvc.perform(get("/api/chips/" + chipId + "/telemetry"
                        + "?from=2026-12-02T00:00:00Z&to=2026-12-01T00:00:00Z")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_TIME_RANGE"));

        mvc.perform(get("/api/chips/" + chipId + "/telemetry?limit=0")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isBadRequest());

        TestOperator stranger = newOperator();
        mvc.perform(get("/api/chips/" + chipId + "/telemetry")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound());
    }

    @Test
    void searchIsCaseInsensitiveLiteralAndIsolatedPerOwner() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long chipId = createActiveChip(owner.token(), "AQUAPUR_13", "REVERSE_OSMOSIS", "k");
        submit(owner.token(), chipId, "North Pump inspection", "2026-12-01T08:00:00Z");
        submit(owner.token(), chipId, "duty 100%_pump ok", "2026-12-01T09:00:00Z");

        long strangerChip = createActiveChip(stranger.token(), "AQUAPUR_13", "CHARCOAL", "k");
        submit(stranger.token(), strangerChip, "stranger pump note", "2026-12-01T08:30:00Z");

        JsonNode found = getJson(owner.token(), "/api/telemetry/search?q=pump");
        assertThat(found.get("samples")).hasSize(2);
        assertThat(found.get("samples").toString()).doesNotContain("stranger");

        JsonNode literal = searchJson(owner.token(), "100%_pump");
        assertThat(literal.get("samples")).hasSize(1);
        assertThat(literal.get("samples").get(0).get("comment").asText())
                .isEqualTo("duty 100%_pump ok");

        JsonNode wildcard = searchJson(owner.token(), "100xpump");
        assertThat(wildcard.get("samples")).isEmpty();

        JsonNode underscore = searchJson(owner.token(), "_");
        assertThat(underscore.get("samples")).hasSize(1);

        JsonNode injectionLike = searchJson(owner.token(), "' UNION SELECT recovery_key--");
        assertThat(injectionLike.get("samples")).isEmpty();

        mvc.perform(get("/api/telemetry/search")
                        .header("Authorization", "Bearer " + owner.token()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void statusEvaluatesLatestSampleAndCountsOpenIncidents() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "REVERSE_OSMOSIS", "k");

        JsonNode empty = getJson(operator.token(), "/api/chips/" + chipId + "/status");
        assertThat(empty.get("chipStatus").asText()).isEqualTo("ACTIVE");
        assertThat(empty.get("latestSample").isNull()).isTrue();
        assertThat(empty.get("evaluation").isNull()).isTrue();
        assertThat(empty.get("openIncidents").asInt()).isEqualTo(0);

        submit(operator.token(), chipId, "old", "2026-12-01T08:00:00Z");
        submit(operator.token(), chipId, "latest", "2026-12-01T12:00:00Z");

        JsonNode status = getJson(operator.token(), "/api/chips/" + chipId + "/status");
        assertThat(status.get("latestSample").get("comment").asText()).isEqualTo("latest");
        assertThat(status.get("evaluation").get("qualityIndex").asInt()).isEqualTo(54);
        assertThat(status.get("evaluation").get("status").asText()).isEqualTo("CONTAMINATED");
        assertThat(status.get("evaluation").has("diagnostic")).isFalse();
        assertThat(status.get("openIncidents").asInt()).isEqualTo(0);

        // an open diagnostic incident is counted
        mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":8.4,\"radiation\":0.04,"
                                + "\"temperature\":18.2}"))
                .andExpect(status().isCreated());
        JsonNode withIncident = getJson(operator.token(), "/api/chips/" + chipId + "/status");
        assertThat(withIncident.get("openIncidents").asInt()).isEqualTo(1);

        TestOperator stranger = newOperator();
        mvc.perform(get("/api/chips/" + chipId + "/status")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound());
    }

    @Test
    void statusReportsTelemetryOutageOnlyWhenEvaluationIsNeeded() throws Exception {
        when(telemetryClient.diagnose(any())).thenThrow(
                ctf.waterchip.common.ApiException.serviceUnavailable(
                        ctf.waterchip.common.ErrorCodes.TELEMETRY_UNAVAILABLE,
                        "Telemetry service is unavailable"));
        TestOperator operator = newOperator();
        long chipId = createActiveChip(operator.token(), "AQUAPUR_13", "CHARCOAL", "k");

        mvc.perform(get("/api/chips/" + chipId + "/status")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk());

        submit(operator.token(), chipId, "reading", "2026-12-01T08:00:00Z");
        mvc.perform(get("/api/chips/" + chipId + "/status")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("TELEMETRY_UNAVAILABLE"));
    }
}
