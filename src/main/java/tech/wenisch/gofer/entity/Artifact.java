package tech.wenisch.gofer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** One file in the bucket, plus everything Gofer knows about it. */
@Entity
@Table(name = "artifact", indexes = {
        @Index(name = "idx_artifact_tool", columnList = "toolName"),
        @Index(name = "idx_artifact_status", columnList = "status")
})
@Getter
@Setter
@NoArgsConstructor
public class Artifact {

    public static final String ANY = "any";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Lower-case slug agents ask for, for example {@code maven}. */
    @Column(nullable = false)
    private String toolName;

    private String displayName;

    @Column(nullable = false)
    private String version = "";

    /** {@code linux}, {@code darwin}, {@code windows} or {@code any}. */
    @Column(nullable = false)
    private String os = ANY;

    /** {@code amd64}, {@code arm64} or {@code any}. */
    @Column(nullable = false)
    private String arch = ANY;

    @Column(nullable = false, unique = true, length = 1024)
    private String s3Key;

    @Column(nullable = false)
    private String fileName;

    private long sizeBytes;

    @Column(length = 64)
    private String sha256;

    private String etag;

    @Enumerated(EnumType.STRING)
    private ArtifactKind kind = ArtifactKind.UNKNOWN;

    @Convert(converter = StringListConverter.class)
    @Column(length = 2000)
    private List<String> aliases = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ArtifactStatus status = ArtifactStatus.DISCOVERED;

    @Enumerated(EnumType.STRING)
    private ArtifactSource source = ArtifactSource.UPLOAD;

    @Column(length = 2000)
    private String summary;

    @Convert(converter = StringListConverter.class)
    @Column(length = 4000)
    private List<String> capabilities = new ArrayList<>();

    @Column(length = 4000)
    private String usage;

    @Convert(converter = StringListConverter.class)
    @Column(length = 1000)
    private List<String> requires = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    private AnalysisStatus analysisStatus = AnalysisStatus.NONE;

    @Column(length = 1000)
    private String analysisError;

    private Instant analyzedAt;

    /** When set, neither the AI nor a rescan overwrites the descriptive fields. */
    private boolean descriptionLockedByAdmin;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant updatedAt;

    private Instant approvedAt;

    /** The scanner no longer finds the object in the bucket, so it cannot be served. */
    private boolean missingFromBucket;

    public boolean isApproved() {
        return status == ArtifactStatus.APPROVED;
    }

    /** Approved by an admin and still present in the bucket. */
    public boolean isServable() {
        return status == ArtifactStatus.APPROVED && !missingFromBucket;
    }
}
