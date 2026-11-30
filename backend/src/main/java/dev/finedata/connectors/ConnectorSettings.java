package dev.finedata.connectors;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("finedata.connectors")
public record ConnectorSettings(Set<String> allowedTargets, int previewLimit) {
    public ConnectorSettings {
        allowedTargets = Set.copyOf(allowedTargets);
        if (previewLimit < 1 || previewLimit > 100) {
            throw new IllegalArgumentException("Preview limit must be between 1 and 100");
        }
    }
}
