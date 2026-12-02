package ctf.waterchip.diagnostic;

import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
public class TelemetryClient {

    private final RestClient restClient;

    public TelemetryClient(RestClient telemetryRestClient) {
        this.restClient = telemetryRestClient;
    }

    public boolean isUp() {
        try {
            restClient.get().uri("/internal/health").retrieve().toBodilessEntity();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public TelemetryDiagnosis diagnose(DiagnoseRequest request) {
        TelemetryDiagnosis diagnosis;
        try {
            diagnosis = restClient.post()
                    .uri("/internal/diagnose")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(TelemetryDiagnosis.class);
        } catch (ResourceAccessException e) {
            throw ApiException.serviceUnavailable(ErrorCodes.TELEMETRY_UNAVAILABLE,
                    "Telemetry service is unavailable");
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().is5xxServerError()) {
                throw ApiException.serviceUnavailable(ErrorCodes.TELEMETRY_UNAVAILABLE,
                        "Telemetry service is unavailable");
            }
            throw new ApiException(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
                    ErrorCodes.INTERNAL_ERROR, "Internal server error");
        }
        if (diagnosis == null) {
            throw ApiException.serviceUnavailable(ErrorCodes.TELEMETRY_UNAVAILABLE,
                    "Telemetry service is unavailable");
        }
        return diagnosis;
    }

    public record DiagnoseRequest(ChipSnapshot chip, Sample sample) {

        public record ChipSnapshot(
                long id,
                String serial,
                String model,
                String settlement,
                String purificationMode,
                String firmwareVersion,
                String recoveryKey
        ) {
        }

        public record Sample(
                double ph,
                double turbidity,
                double radiation,
                double temperature
        ) {
        }
    }

    public record TelemetryDiagnosis(
            int qualityIndex,
            int filterWearPercent,
            String status,
            String failureRisk,
            String recommendedMode,
            String diagnostic
    ) {
    }
}
