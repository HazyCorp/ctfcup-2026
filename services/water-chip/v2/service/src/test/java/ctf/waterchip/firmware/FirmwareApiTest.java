package ctf.waterchip.firmware;

import com.fasterxml.jackson.databind.JsonNode;
import ctf.waterchip.ApiTestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FirmwareApiTest extends ApiTestSupport {

    @Test
    void listContainsSeededFirmware() throws Exception {
        TestOperator operator = newOperator();
        JsonNode list = getJson(operator.token(), "/api/firmware");
        assertThat(list).hasSize(4);
        assertThat(list.toString()).contains("FW-AQUA-1.0", "FW-AQUA-2.0", "FW-MOLE-1.0", "FW-MOLE-2.0");
    }

    @Test
    void filtersByModelAndMode() throws Exception {
        TestOperator operator = newOperator();

        JsonNode aqua = getJson(operator.token(), "/api/firmware?model=AQUAPUR_13");
        assertThat(aqua).hasSize(2);

        JsonNode uv = getJson(operator.token(), "/api/firmware?mode=UV");
        assertThat(uv).hasSize(3);

        JsonNode aquaRo = getJson(operator.token(), "/api/firmware?model=AQUAPUR_13&mode=REVERSE_OSMOSIS");
        assertThat(aquaRo).hasSize(2);
        for (JsonNode fw : aquaRo) {
            assertThat(fw.get("compatibleModel").asText()).isEqualTo("AQUAPUR_13");
            assertThat(fw.get("supportedModes").toString()).contains("REVERSE_OSMOSIS");
        }
    }

    @Test
    void getByIdAndUnknownId() throws Exception {
        TestOperator operator = newOperator();
        JsonNode list = getJson(operator.token(), "/api/firmware?model=MOLE_8");
        long id = list.get(0).get("id").asLong();

        mvc.perform(get("/api/firmware/" + id).header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.compatibleModel").value("MOLE_8"))
                .andExpect(jsonPath("$.supportedModes").isArray());

        mvc.perform(get("/api/firmware/999999").header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("FIRMWARE_NOT_FOUND"));
    }

    @Test
    void invalidFilterIsRejected() throws Exception {
        TestOperator operator = newOperator();
        mvc.perform(get("/api/firmware?model=TERMINATOR").header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        mvc.perform(get("/api/firmware").header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk());

        mvc.perform(get("/api/firmware"))
                .andExpect(status().isUnauthorized());
    }
}
