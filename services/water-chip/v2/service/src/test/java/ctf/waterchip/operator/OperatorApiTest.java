package ctf.waterchip.operator;

import ctf.waterchip.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OperatorApiTest extends ApiTestSupport {

    @Test
    void registerLoginMeLogoutFlow() throws Exception {
        TestOperator operator = newOperator();

        mvc.perform(get("/api/operators/me").header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.callsign").value(operator.callsign()))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        String loginBody = mvc.perform(post("/api/operators/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callsign\":\"" + operator.callsign() + "\",\"password\":\""
                                + operator.password() + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String secondToken = objectMapper.readTree(loginBody).get("token").asText();
        assertThat(secondToken).isNotEqualTo(operator.token());

        mvc.perform(post("/api/operators/logout").header("Authorization", "Bearer " + secondToken))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/operators/me").header("Authorization", "Bearer " + secondToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/operators/me").header("Authorization", "Bearer " + operator.token()))
                .andExpect(status().isOk());
    }

    @Test
    void callsignUniquenessIsCaseInsensitive() throws Exception {
        TestOperator operator = newOperator();
        mvc.perform(post("/api/operators/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callsign\":\"" + operator.callsign().toUpperCase()
                                + "\",\"password\":\"password-123\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CALLSIGN_TAKEN"));
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        TestOperator operator = newOperator();
        mvc.perform(post("/api/operators/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callsign\":\"" + operator.callsign()
                                + "\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void invalidRegistrationPayloadsAreRejected() throws Exception {
        mvc.perform(post("/api/operators/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callsign\":\"ab\",\"password\":\"password-123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        mvc.perform(post("/api/operators/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callsign\":\"bad callsign!\",\"password\":\"password-123\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/operators/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callsign\":\"valid_name\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anonymousAndGarbageTokensAreRejected() throws Exception {
        mvc.perform(get("/api/chips"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/chips").header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/chips").header("Authorization", "Basic abc"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void oversizedBodyIsRejected() throws Exception {
        String huge = "x".repeat(70 * 1024);
        mvc.perform(post("/api/operators/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callsign\":\"valid_name\",\"password\":\"" + huge + "\"}"))
                .andExpect(status().isPayloadTooLarge());
    }

    @Test
    void malformedJsonIsRejected() throws Exception {
        mvc.perform(post("/api/operators/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }
}
