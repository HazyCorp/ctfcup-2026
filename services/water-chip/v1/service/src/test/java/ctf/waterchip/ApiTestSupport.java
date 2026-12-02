package ctf.waterchip;

import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class ApiTestSupport {

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected ObjectMapper objectMapper;

    protected record TestOperator(String callsign, String password, long id, String token) {
    }

    protected TestOperator newOperator() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String callsign = "op_" + suffix;
        String password = "password-" + suffix;
        MvcResult result = mvc.perform(post("/api/operators/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callsign\":\"" + callsign + "\",\"password\":\"" + password + "\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return new TestOperator(callsign, password,
                body.get("operator").get("id").asLong(), body.get("token").asText());
    }

    protected JsonNode getJson(String token, String url) throws Exception {
        MvcResult result = mvc.perform(get(url)
                        .header("Authorization", "Bearer " + token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    protected long createStation(String token) throws Exception {
        MvcResult result = mvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Station " + UUID.randomUUID().toString().substring(0, 8)
                                + "\",\"region\":\"Zone\",\"intakeType\":\"GROUNDWATER\","
                                + "\"reservoirCapacityLiters\":250000}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    protected long createChip(String token, String model, String mode, String recoveryKey) throws Exception {
        MvcResult result = mvc.perform(post("/api/chips")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"" + model + "\",\"settlement\":\"Vault 13\","
                                + "\"purificationMode\":\"" + mode + "\",\"recoveryKey\":\"" + recoveryKey + "\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    protected long compatibleFirmwareId(String token, String model, String mode) throws Exception {
        JsonNode list = getJson(token, "/api/firmware?model=" + model + "&mode=" + mode);
        if (!list.isArray() || list.isEmpty()) {
            throw new IllegalStateException("no compatible firmware for " + model + "/" + mode);
        }
        return list.get(0).get("id").asLong();
    }

    protected void assignFirmware(String token, long chipId, long firmwareId) throws Exception {
        mvc.perform(post("/api/chips/" + chipId + "/firmware")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firmwareId\":" + firmwareId + "}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    protected void installChip(String token, long chipId, long stationId) throws Exception {
        mvc.perform(post("/api/chips/" + chipId + "/install")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":" + stationId + "}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    protected void activateChip(String token, long chipId) throws Exception {
        mvc.perform(post("/api/chips/" + chipId + "/activate")
                        .header("Authorization", "Bearer " + token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    protected long createActiveChip(String token, String model, String mode, String recoveryKey)
            throws Exception {
        long stationId = createStation(token);
        long chipId = createChip(token, model, mode, recoveryKey);
        assignFirmware(token, chipId, compatibleFirmwareId(token, model, mode));
        installChip(token, chipId, stationId);
        activateChip(token, chipId);
        return chipId;
    }
}
