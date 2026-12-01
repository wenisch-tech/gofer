package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import tech.wenisch.gofer.entity.AnalysisStatus;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactKind;
import tech.wenisch.gofer.entity.BinaryRequest;
import tech.wenisch.gofer.repository.BinaryRequestRepository;
import tech.wenisch.gofer.entity.RequestStatus;
import tech.wenisch.gofer.util.Names;

import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hashes, inspects and describes an artifact in the background. Every step is optional in the sense
 * that a failure still leaves a usable catalog entry: the heuristic description is applied even when
 * the AI is unreachable.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArtifactAnalysisService {

    private final CatalogService catalog;
    private final S3Storage storage;
    private final ArtifactInspector inspector;
    private final AiAnalysisService ai;
    private final BinaryRequestRepository requests;

    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

    @Async("analysisExecutor")
    public void analyzeAsync(Long artifactId) {
        analyze(artifactId);
    }

    public void analyze(Long artifactId) {
        if (!inFlight.add(artifactId)) {
            return;
        }
        try {
            Artifact artifact = catalog.find(artifactId).orElse(null);
            if (artifact == null || artifact.isMissingFromBucket()) {
                return;
            }
            String key = artifact.getS3Key();

            HashResult hash = null;
            if (artifact.getSha256() == null || artifact.getSha256().isBlank()) {
                hash = hash(key);
            }
            ArtifactInspector.Inspection inspection = inspector.inspect(artifact.getFileName(), () -> storage.open(key));
            Description baseline = DescriptionHeuristics.describe(artifact, inspection);

            Description description = baseline;
            AnalysisStatus status = AnalysisStatus.DONE;
            String error = null;
            if (ai.isAvailable()) {
                try {
                    description = ai.analyze(artifact, inspection, baseline, requestHints(artifact));
                } catch (RuntimeException e) {
                    status = AnalysisStatus.FAILED;
                    error = Names.clean(e.getClass().getSimpleName() + ": " + e.getMessage(), 900);
                    log.warn("AI analysis of {} failed: {}", artifact.getFileName(), e.toString());
                }
            }

            // Reload: an admin may have edited the entry while the file was being read.
            Artifact fresh = catalog.find(artifactId).orElse(null);
            if (fresh == null) {
                return;
            }
            if (hash != null) {
                fresh.setSha256(hash.sha256());
                fresh.setSizeBytes(hash.bytes());
            }
            fresh.setKind(inspection.kind());
            if (isNative(inspection.kind())) {
                fresh.setOs(inspection.os());
                fresh.setArch(inspection.arch());
            } else {
                if (Artifact.ANY.equals(fresh.getOs())) {
                    fresh.setOs(inspection.os());
                }
                if (Artifact.ANY.equals(fresh.getArch())) {
                    fresh.setArch(inspection.arch());
                }
            }
            // A failed AI call must not replace a good description with the plain heuristic one.
            boolean keepExisting = status == AnalysisStatus.FAILED && fresh.getSummary() != null
                    && !fresh.getSummary().isBlank();
            if (!fresh.isDescriptionLockedByAdmin() && !keepExisting) {
                fresh.setDisplayName(description.displayName());
                fresh.setSummary(description.summary());
                fresh.setCapabilities(new ArrayList<>(description.capabilities()));
                // Keep aliases that are already there (for example the name derived from the file name).
                java.util.Set<String> aliases = new java.util.LinkedHashSet<>(fresh.getAliases());
                description.aliases().stream().filter(a -> !a.equals(fresh.getToolName())).forEach(aliases::add);
                fresh.setAliases(new ArrayList<>(aliases.stream().limit(20).toList()));
                fresh.setUsage(description.usage());
                fresh.setRequires(new ArrayList<>(description.requires()));
            }
            fresh.setAnalysisStatus(status);
            fresh.setAnalysisError(error);
            fresh.setAnalyzedAt(Instant.now());
            catalog.save(fresh);
        } catch (IOException | RuntimeException e) {
            log.warn("Analysis of artifact {} failed", artifactId, e);
        } finally {
            inFlight.remove(artifactId);
        }
    }

    private List<String> requestHints(Artifact artifact) {
        List<String> names = new ArrayList<>();
        for (BinaryRequest r : requests.findAllByNormalizedNameAndStatus(artifact.getToolName(), RequestStatus.PENDING)) {
            names.add(r.getRequestedName());
        }
        return names.stream().distinct().limit(10).toList();
    }

    private static boolean isNative(ArtifactKind kind) {
        return kind == ArtifactKind.ELF || kind == ArtifactKind.MACHO || kind == ArtifactKind.PE;
    }

    record HashResult(String sha256, long bytes) {
    }

    private HashResult hash(String key) throws IOException {
        try (InputStream raw = storage.open(key)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (DigestInputStream in = new DigestInputStream(raw, digest)) {
                byte[] buffer = new byte[256 * 1024];
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    total += n;
                }
            }
            return new HashResult(HexFormat.of().formatHex(digest.digest()), total);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
