package tech.wenisch.gofer.service;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.DownloadChannel;
import tech.wenisch.gofer.entity.DownloadEvent;
import tech.wenisch.gofer.entity.DownloadOutcome;
import tech.wenisch.gofer.repository.DownloadEventRepository;

import java.time.Instant;

/** Records every download attempt, in the database and in the metrics. */
@Service
@RequiredArgsConstructor
public class DownloadTracker {

    private final DownloadEventRepository events;
    private final MeterRegistry meters;

    public record Attempt(Agent agent, Artifact artifact, Long requestId, DownloadChannel channel,
                          String remoteAddress, String userAgent, Instant startedAt) {
    }

    @Transactional
    public DownloadEvent record(Attempt attempt, long bytesSent, DownloadOutcome outcome) {
        DownloadEvent event = new DownloadEvent();
        event.setAgent(attempt.agent());
        event.setArtifact(attempt.artifact());
        event.setRequestId(attempt.requestId() == null || attempt.requestId() == 0 ? null : attempt.requestId());
        event.setChannel(attempt.channel());
        event.setRemoteAddress(attempt.remoteAddress());
        event.setUserAgent(attempt.userAgent() == null ? null
                : attempt.userAgent().substring(0, Math.min(attempt.userAgent().length(), 500)));
        event.setStartedAt(attempt.startedAt());
        event.setDurationMs(Math.max(0, Instant.now().toEpochMilli() - attempt.startedAt().toEpochMilli()));
        event.setBytesSent(bytesSent);
        event.setOutcome(outcome);
        DownloadEvent saved = events.save(event);

        String tool = attempt.artifact().getToolName();
        meters.counter("gofer.downloads", "tool", tool, "outcome", outcome.name().toLowerCase()).increment();
        meters.counter("gofer.download.bytes", "tool", tool).increment(bytesSent);
        return saved;
    }
}
