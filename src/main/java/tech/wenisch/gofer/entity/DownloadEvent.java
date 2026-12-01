package tech.wenisch.gofer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** One download attempt, kept for the audit trail and the statistics page. */
@Entity
@Table(name = "download_event", indexes = {
        @Index(name = "idx_download_started", columnList = "startedAt"),
        @Index(name = "idx_download_artifact", columnList = "artifact_id")
})
@Getter
@Setter
@NoArgsConstructor
public class DownloadEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "agent_id")
    private Agent agent;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "artifact_id")
    private Artifact artifact;

    /** The request this download fulfils, when it came from one. */
    private Long requestId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DownloadChannel channel = DownloadChannel.DIRECT;

    private String remoteAddress;

    @Column(length = 512)
    private String userAgent;

    @Column(nullable = false)
    private Instant startedAt;

    private long durationMs;

    private long bytesSent;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DownloadOutcome outcome = DownloadOutcome.FAILED;
}
