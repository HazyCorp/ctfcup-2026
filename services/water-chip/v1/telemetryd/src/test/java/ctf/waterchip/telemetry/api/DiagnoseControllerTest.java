package ctf.waterchip.telemetry.api;

import ctf.waterchip.telemetry.diagnostic.DiagnosticEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DiagnoseController.class)
@Import(DiagnosticEngine.class)
class DiagnoseControllerTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void healthReturnsOk() throws Exception {
        mvc.perform(get("/internal/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void validRequestReturnsDiagnosis() throws Exception {
        String body = """
                {
                  "chip": {
                    "id": 1042,
                    "serial": "WC-001042",
                    "model": "AQUAPUR_13",
                    "settlement": "Vault 13",
                    "purificationMode": "REVERSE_OSMOSIS",
                    "firmwareVersion": "FW-AQUA-2.0",
                    "recoveryKey": "FLAG{example}"
                  },
                  "sample": {"ph": 7.12, "turbidity": 8.4, "radiation": 0.04, "temperature": 18.2}
                }
                """;
        mvc.perform(post("/internal/diagnose").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qualityIndex").value(52))
                .andExpect(jsonPath("$.filterWearPercent").value(69))
                .andExpect(jsonPath("$.status").value("CONTAMINATED"))
                .andExpect(jsonPath("$.failureRisk").value("MEDIUM"))
                .andExpect(jsonPath("$.recommendedMode").value("REVERSE_OSMOSIS"))
                .andExpect(jsonPath("$.diagnostic").isString());
    }

    @Test
    void outOfRangeSampleIsRejected() throws Exception {
        String body = """
                {
                  "chip": {
                    "id": 1,
                    "serial": "WC-000001",
                    "model": "MOLE_8",
                    "settlement": "Vault 15",
                    "purificationMode": "UV",
                    "firmwareVersion": "FW-MOLE-1.0",
                    "recoveryKey": "k"
                  },
                  "sample": {"ph": 15.0, "turbidity": 1.0, "radiation": 0.01, "temperature": 20.0}
                }
                """;
        mvc.perform(post("/internal/diagnose").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void malformedJsonIsRejected() throws Exception {
        mvc.perform(post("/internal/diagnose").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }
}
