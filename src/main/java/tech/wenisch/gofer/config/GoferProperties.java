package tech.wenisch.gofer.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Gofer-specific settings, bound from {@code gofer.*} (see {@code application.yml} for the env names). */
@Data
@Component
@ConfigurationProperties(prefix = "gofer")
public class GoferProperties {

    /** Global default for outbound TLS verification; each client below can override it. */
    private boolean insecureSkipTlsVerify = true;
    /** Optional PEM bundle added to the trust store when verification is on. */
    private String extraCaCerts = "";
    /** Base URL agents use to reach Gofer. Derived from the request when blank. */
    private String publicUrl = "";
    /** HMAC key for signed download URLs. Generated into the data dir when blank. */
    private String signingKey = "";
    private Duration downloadUrlTtl = Duration.ofHours(1);
    private Mcp mcp = new Mcp();
    private Catalog catalog = new Catalog();
    private Ai ai = new Ai();

    @Data
    public static class Mcp {
        private Duration sessionIdleTimeout = Duration.ofMinutes(30);
        private long maxSessions = 1000;
    }

    @Data
    public static class Catalog {
        private Duration scanInterval = Duration.ofMinutes(10);
        /** How long after startup the first scan runs. */
        private Duration scanInitialDelay = Duration.ofSeconds(30);
        private boolean autoApproveDiscovered;
    }

    @Data
    public static class Ai {
        private boolean enabled;
        private boolean insecureSkipTlsVerify = true;
    }
}
