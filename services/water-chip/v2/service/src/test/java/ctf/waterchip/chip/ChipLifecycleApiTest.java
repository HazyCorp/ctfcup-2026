package ctf.waterchip.chip;

import com.fasterxml.jackson.databind.JsonNode;
import ctf.waterchip.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChipLifecycleApiTest extends ApiTestSupport {

    @Test
    void createReturnsMaintenanceViewWithSerialAndRecoveryKey() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createChip(operator.token(), "AQUAPUR_13", "REVERSE_OSMOSIS", "key-material-1");

        JsonNode maintenance = getJson(operator.token(), "/api/chips/" + chipId + "?view=maintenance");
        assertThat(maintenance.get("serial").asText())
                .isEqualTo("WC-" + String.format("%06d", chipId));
        assertThat(maintenance.get("status").asText()).isEqualTo("WAREHOUSE");
        assertThat(maintenance.get("recoveryKey").asText()).isEqualTo("key-material-1");
        assertThat(maintenance.get("stationId").isNull()).isTrue();
        assertThat(maintenance.get("firmware").isNull()).isTrue();
    }

    @Test
    void summaryAndTechnicalNeverContainRecoveryKey() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long chipId = createActiveChip(owner.token(), "AQUAPUR_13", "CHARCOAL", "super-secret-key");

        JsonNode summary = getJson(stranger.token(), "/api/chips/" + chipId + "?view=summary");
        assertThat(summary.has("recoveryKey")).isFalse();
        assertThat(summary.get("owner").get("callsign").asText()).isEqualTo(owner.callsign());

        JsonNode technical = getJson(stranger.token(), "/api/chips/" + chipId + "?view=technical");
        assertThat(technical.has("recoveryKey")).isFalse();
        assertThat(technical.get("firmware").get("version").asText()).startsWith("FW-AQUA");
        assertThat(technical.get("status").asText()).isEqualTo("ACTIVE");

        JsonNode own = getJson(owner.token(), "/api/chips/" + chipId + "?view=maintenance");
        assertThat(own.get("recoveryKey").asText()).isEqualTo("super-secret-key");

        JsonNode list = getJson(owner.token(), "/api/chips");
        assertThat(list.toString()).doesNotContain("recoveryKey").doesNotContain("super-secret-key");

        JsonNode station = getJson(stranger.token(),
                "/api/stations/" + technical.get("stationId").asLong());
        assertThat(station.toString()).doesNotContain("super-secret-key");
    }

    @Test
    void unknownViewIsRejected() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createChip(operator.token(), "MOLE_8", "UV", "k");
        mvc.perform(get("/api/chips/" + chipId + "?view=full")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void fullLifecycleTransitions() throws Exception {
        TestOperator operator = newOperator();
        long stationId = createStation(operator.token());
        long chipId = createChip(operator.token(), "AQUAPUR_13", "REVERSE_OSMOSIS", "k");
        long firmwareId = compatibleFirmwareId(operator.token(), "AQUAPUR_13", "REVERSE_OSMOSIS");

        assignFirmware(operator.token(), chipId, firmwareId);

        mvc.perform(post("/api/chips/" + chipId + "/install")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSTALLED"))
                .andExpect(jsonPath("$.stationId").value(stationId));

        mvc.perform(post("/api/chips/" + chipId + "/activate")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mvc.perform(post("/api/chips/" + chipId + "/maintenance")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MAINTENANCE"));

        mvc.perform(post("/api/chips/" + chipId + "/activate")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mvc.perform(post("/api/chips/" + chipId + "/decommission")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECOMMISSIONED"));

        mvc.perform(patch("/api/chips/" + chipId)
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"settlement\":\"Vault 15\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CHIP_STATE"));

        mvc.perform(post("/api/chips/" + chipId + "/decommission")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CHIP_STATE"));
    }

    @Test
    void invalidTransitionsAreConflicts() throws Exception {
        TestOperator operator = newOperator();
        long stationId = createStation(operator.token());
        long chipId = createChip(operator.token(), "AQUAPUR_13", "CHARCOAL", "k");
        long firmwareId = compatibleFirmwareId(operator.token(), "AQUAPUR_13", "CHARCOAL");

        mvc.perform(post("/api/chips/" + chipId + "/install")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CHIP_STATE"));

        mvc.perform(post("/api/chips/" + chipId + "/activate")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isConflict());

        mvc.perform(post("/api/chips/" + chipId + "/maintenance")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isConflict());

        assignFirmware(operator.token(), chipId, firmwareId);
        installChip(operator.token(), chipId, stationId);

        mvc.perform(post("/api/chips/" + chipId + "/install")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CHIP_STATE"));
    }

    @Test
    void incompatibleFirmwareIsRejected() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createChip(operator.token(), "MOLE_8", "UV", "k");
        long aquaFirmware = compatibleFirmwareId(operator.token(), "AQUAPUR_13", "CHARCOAL");

        mvc.perform(post("/api/chips/" + chipId + "/firmware")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firmwareId\":" + aquaFirmware + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INCOMPATIBLE_FIRMWARE"));

        mvc.perform(post("/api/chips/" + chipId + "/firmware")
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firmwareId\":999999}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("FIRMWARE_NOT_FOUND"));
    }

    @Test
    void activationChecksModeCompatibility() throws Exception {
        TestOperator operator = newOperator();
        long stationId = createStation(operator.token());
        long chipId = createChip(operator.token(), "AQUAPUR_13", "MULTI_STAGE", "k");
        long firmware10 = firmwareIdByVersion(operator.token(), "FW-AQUA-1.0");

        assignFirmware(operator.token(), chipId, firmware10);
        installChip(operator.token(), chipId, stationId);

        mvc.perform(post("/api/chips/" + chipId + "/activate")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INCOMPATIBLE_FIRMWARE"));

        mvc.perform(patch("/api/chips/" + chipId)
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purificationMode\":\"CHARCOAL\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/chips/" + chipId + "/activate")
                        .header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void patchUpdatesOnlyAllowedFields() throws Exception {
        TestOperator operator = newOperator();
        long chipId = createChip(operator.token(), "AQUAPUR_13", "CHARCOAL", "original-key");

        mvc.perform(patch("/api/chips/" + chipId)
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"settlement\":\"Vault 15\",\"purificationMode\":\"UV\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settlement").value("Vault 15"))
                .andExpect(jsonPath("$.purificationMode").value("UV"));

        mvc.perform(patch("/api/chips/" + chipId)
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recoveryKey\":\"forged\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(patch("/api/chips/" + chipId)
                        .header("Authorization", "Bearer " + operator.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isBadRequest());

        JsonNode maintenance = getJson(operator.token(), "/api/chips/" + chipId + "?view=maintenance");
        assertThat(maintenance.get("recoveryKey").asText()).isEqualTo("original-key");
    }

    @Test
    void foreignMaintenanceViewIsHidden() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long chipId = createChip(owner.token(), "AQUAPUR_13", "CHARCOAL", "private-key");

        mvc.perform(get("/api/chips/" + chipId + "?view=maintenance")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CHIP_NOT_FOUND"));

        JsonNode own = getJson(owner.token(), "/api/chips/" + chipId + "?view=maintenance");
        assertThat(own.get("recoveryKey").asText()).isEqualTo("private-key");
    }

    @Test
    void foreignChipOperationsAreHidden() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long stationId = createStation(owner.token());
        long chipId = createChip(owner.token(), "AQUAPUR_13", "CHARCOAL", "k");

        mvc.perform(patch("/api/chips/" + chipId)
                        .header("Authorization", "Bearer " + stranger.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"settlement\":\"Nowhere\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CHIP_NOT_FOUND"));

        mvc.perform(post("/api/chips/" + chipId + "/firmware")
                        .header("Authorization", "Bearer " + stranger.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firmwareId\":1}"))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/chips/" + chipId + "/install")
                        .header("Authorization", "Bearer " + stranger.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/chips/" + chipId + "/activate")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/chips/" + chipId + "/decommission")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + stranger.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ph\":7.0,\"turbidity\":1.0,\"radiation\":0.01,\"temperature\":20.0}"))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/chips/" + chipId + "/diagnostics")
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isNotFound());
    }

    @Test
    void installOnForeignStationIsForbidden() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long foreignStation = createStation(stranger.token());
        long chipId = createChip(owner.token(), "AQUAPUR_13", "CHARCOAL", "k");
        assignFirmware(owner.token(), chipId, compatibleFirmwareId(owner.token(), "AQUAPUR_13", "CHARCOAL"));

        mvc.perform(post("/api/chips/" + chipId + "/install")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + foreignStation + "}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mvc.perform(post("/api/chips/" + chipId + "/install")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":999999}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STATION_NOT_FOUND"));
    }

    @Test
    void listOwnChips() throws Exception {
        TestOperator operator = newOperator();
        TestOperator other = newOperator();
        createChip(operator.token(), "AQUAPUR_13", "CHARCOAL", "k1");
        createChip(operator.token(), "MOLE_8", "UV", "k2");
        createChip(other.token(), "MOLE_8", "UV", "k3");

        JsonNode own = getJson(operator.token(), "/api/chips");
        assertThat(own).hasSize(2);
        assertThat(own.get(0).get("owner").get("callsign").asText()).isEqualTo(operator.callsign());
    }

    private long firmwareIdByVersion(String token, String version) throws Exception {
        JsonNode list = getJson(token, "/api/firmware");
        for (JsonNode fw : list) {
            if (fw.get("version").asText().equals(version)) {
                return fw.get("id").asLong();
            }
        }
        throw new IllegalStateException("firmware not found: " + version);
    }
}
