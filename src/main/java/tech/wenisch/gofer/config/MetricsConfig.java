package tech.wenisch.gofer.config;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tech.wenisch.gofer.entity.ArtifactStatus;
import tech.wenisch.gofer.entity.RequestStatus;
import tech.wenisch.gofer.repository.ArtifactRepository;
import tech.wenisch.gofer.repository.BinaryRequestRepository;

/** Gauges for what is waiting and what is on offer; downloads are counted where they happen. */
@Configuration
public class MetricsConfig {

    @Bean
    public MeterBinder goferGauges(BinaryRequestRepository requests, ArtifactRepository artifacts) {
        return (MeterRegistry registry) -> {
            for (RequestStatus status : RequestStatus.values()) {
                Gauge.builder("gofer.requests", requests, r -> r.countByStatus(status))
                        .description("Requests by status").tag("status", status.name().toLowerCase())
                        .register(registry);
            }
            for (ArtifactStatus status : ArtifactStatus.values()) {
                Gauge.builder("gofer.catalog.artifacts", artifacts, a -> a.countByStatus(status))
                        .description("Catalog entries by status").tag("status", status.name().toLowerCase())
                        .register(registry);
            }
        };
    }
}
