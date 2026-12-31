package apptive.fin.global.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "monitoring")
public record MonitoringProperties(
        String metricsToken,
        String operators
) {
}
