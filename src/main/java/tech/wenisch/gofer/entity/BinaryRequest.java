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

/** What an agent asked for that Gofer could not hand out yet. */
@Entity
@Table(name = "binary_request", indexes = {
        @Index(name = "idx_request_status", columnList = "status"),
        @Index(name = "idx_request_name", columnList = "normalizedName")
})
@Getter
@Setter
@NoArgsConstructor
public class BinaryRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "agent_id")
    private Agent agent;

    /** The name as the agent wrote it. */
    @Column(nullable = false)
    private String requestedName;

    /** Lower-cased, trimmed form used to group and match requests. */
    @Column(nullable = false)
    private String normalizedName;

    private String versionConstraint;

    @Column(nullable = false)
    private String os = Artifact.ANY;

    @Column(nullable = false)
    private String arch = Artifact.ANY;

    @Column(length = 2000)
    private String reason;

    /** How often agents asked while this request was open. */
    private int requestCount = 1;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RequestStatus status = RequestStatus.PENDING;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "artifact_id")
    private Artifact artifact;

    @Column(length = 1000)
    private String adminNote;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant updatedAt;

    private Instant resolvedAt;

    private String resolvedBy;
}
