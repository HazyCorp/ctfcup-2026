package ctf.waterchip.regional;

import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import ctf.waterchip.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RegionalReportApiTest extends ApiTestSupport {

    private long createStationInRegion(String token, String name, String region) throws Exception {
        var result = mvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"region\":\"" + region + "\","
                                + "\"intakeType\":\"GROUNDWATER\",\"reservoirCapacityLiters\":1000}"))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    private void submitTelemetry(String token, long chipId, String comment, String measuredAt)
            throws Exception {
        mvc.perform(post("/api/chips/" + chipId + "/telemetry")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":8.4,\"radiation\":0.04,"
                                + "\"temperature\":18.2,\"comment\":\"" + comment + "\","
                                + "\"measuredAt\":\"" + measuredAt + "\"}"))
                .andExpect(status().isCreated());
    }

    private long createInstalledChip(String token, long stationId, String recoveryKey)
            throws Exception {
        long chipId = createChip(token, "AQUAPUR_13", "REVERSE_OSMOSIS", recoveryKey);
        assignFirmware(token, chipId, compatibleFirmwareId(token, "AQUAPUR_13", "REVERSE_OSMOSIS"));
        installChip(token, chipId, stationId);
        return chipId;
    }

    @Test
    void reportCollectsOwnTelemetryOfTheSameRegion() throws Exception {
        TestOperator operator = newOperator();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String region = "Region " + suffix;
        long stationId = createStationInRegion(operator.token(), "North Plant " + suffix, region);
        long otherRegionStation = createStationInRegion(operator.token(),
                "South Plant " + suffix, "Elsewhere " + suffix);
        long chipId = createInstalledChip(operator.token(), stationId, "key-A");
        long farChipId = createInstalledChip(operator.token(), otherRegionStation, "key-B");

        submitTelemetry(operator.token(), chipId, "first reading", "2026-12-01T08:00:00Z");
        submitTelemetry(operator.token(), chipId, "second reading", "2026-12-01T09:00:00Z");
        submitTelemetry(operator.token(), farChipId, "far reading", "2026-12-01T08:30:00Z");

        String body = mvc.perform(post("/api/reports/regional")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sourceStationId").value(stationId))
                .andExpect(jsonPath("$.region").value(region))
                .andReturn().getResponse().getContentAsString();

        JsonNode report = objectMapper.readTree(body);
        JsonNode rows = report.get("rows");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("comment").asText()).isEqualTo("second reading");
        assertThat(rows.get(1).get("comment").asText()).isEqualTo("first reading");
        assertThat(rows.get(0).get("stationName").asText()).isEqualTo("North Plant " + suffix);
        assertThat(rows.get(0).get("chipSerial").asText()).startsWith("WC-");
        assertThat(rows.get(0).get("turbidity").asDouble()).isEqualTo(8.4);
        assertThat(body).doesNotContain("key-A").doesNotContain("recoveryKey");

        long reportId = report.get("id").asLong();
        JsonNode list = getJson(operator.token(), "/api/reports/regional");
        assertThat(list.get("reports")).isNotEmpty();
        assertThat(list.get("reports").get(0).has("rows")).isFalse();
        assertThat(list.get("reports").get(0).get("id").asLong()).isEqualTo(reportId);

        JsonNode full = getJson(operator.token(), "/api/reports/regional/" + reportId);
        assertThat(full.get("rows")).hasSize(2);
        assertThat(full.get("rows").get(1).get("comment").asText()).isEqualTo("first reading");
    }

    @Test
    void reportForEmptyRegionHasNoRows() throws Exception {
        TestOperator operator = newOperator();
        String region = "Empty " + UUID.randomUUID().toString().substring(0, 8);
        long stationId = createStationInRegion(operator.token(), "Lonely Plant", region);

        mvc.perform(post("/api/reports/regional")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rows").isEmpty());
    }

    @Test
    void reportsAreHiddenFromOtherOperators() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        String region = "Hidden " + UUID.randomUUID().toString().substring(0, 8);
        long stationId = createStationInRegion(owner.token(), "Owner Plant", region);

        String body = mvc.perform(post("/api/reports/regional")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long reportId = objectMapper.readTree(body).get("id").asLong();

        mvc.perform(get("/api/reports/regional/" + reportId)
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("REPORT_NOT_FOUND"));

        JsonNode strangerList = getJson(stranger.token(), "/api/reports/regional");
        assertThat(strangerList.get("reports").toString()).doesNotContain("\"id\":" + reportId);

        mvc.perform(post("/api/reports/regional")
                        .header("Authorization", "Bearer " + stranger.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STATION_NOT_FOUND"));
    }

    @Test
    void regionWithApostropheDoesNotLeakInternals() throws Exception {
        TestOperator operator = newOperator();
        String region = "St. Mary's Exclusion Zone";
        long stationId = createStationInRegion(operator.token(), "Chapel Plant", region);
        long chipId = createInstalledChip(operator.token(), stationId, "key-C");
        submitTelemetry(operator.token(), chipId, "quiet reading", "2026-12-01T08:00:00Z");

        var result = mvc.perform(post("/api/reports/regional")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andReturn().getResponse();

        assertThat(result.getStatus()).isIn(201, 500);
        if (result.getStatus() == 500) {
            assertThat(result.getContentAsString()).doesNotContain("SELECT")
                    .doesNotContain("Exception");
        }
    }
}
