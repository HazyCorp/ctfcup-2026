package ctf.waterchip.common;

import ctf.waterchip.ApiTestSupport;
import ctf.waterchip.diagnostic.TelemetryClient;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthApiTest extends ApiTestSupport {

    @MockitoBean
    private TelemetryClient telemetryClient;

    @Test
    void healthIsOkWhenDependenciesAreUp() throws Exception {
        when(telemetryClient.isUp()).thenReturn(true);
        mvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void healthIsUnavailableWhenTelemetryIsDown() throws Exception {
        when(telemetryClient.isUp()).thenReturn(false);
        mvc.perform(get("/health"))
                .andExpect(status().isServiceUnavailable());
    }
}
