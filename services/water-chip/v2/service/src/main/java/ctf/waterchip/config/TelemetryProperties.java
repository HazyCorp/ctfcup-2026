package ctf.waterchip.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "telemetryd")
public record TelemetryProperties(
        String url,
        int connectTimeoutMs,
        int readTimeoutMs
) {
}
