package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.model.S3Object;
import tech.wenisch.gofer.config.GoferProperties;
import tech.wenisch.gofer.entity.AnalysisStatus;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactSource;
import tech.wenisch.gofer.entity.ArtifactStatus;
import tech.wenisch.gofer.util.FileNameParser;
import tech.wenisch.gofer.util.Names;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps the catalog in step with the bucket: files someone put there with s3webui or {@code mc} show
 * up as "discovered" until an admin approves them, and files that vanished stop being served.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BucketScanner {

    private static final Pattern PLATFORM = Pattern.compile("^([a-z0-9]+)-([a-z0-9_]+)$");
    private static final Set<String> SIDECAR_SUFFIXES = Set.of(".sha256", ".sha512", ".sha1", ".md5", ".asc", ".sig", ".pem");

    private final S3Storage storage;
    private final CatalogService catalog;
    private final ArtifactAnalysisService analysis;
    private final GoferProperties props;

    private final AtomicBoolean running = new AtomicBoolean();

    public record ScanResult(int added, int changed, int missing, int total, boolean skipped) {
    }

    @Scheduled(initialDelayString = "#{@goferProperties.catalog.scanInitialDelay.toMillis()}", fixedDelayString = "#{@goferProperties.catalog.scanInterval.toMillis()}")
    public void scheduledScan() {
        try {
            scan();
        } catch (RuntimeException e) {
            log.warn("Bucket scan failed: {}", e.getMessage());
        }
    }

    public ScanResult scan() {
        if (!running.compareAndSet(false, true)) {
            return new ScanResult(0, 0, 0, 0, true);
        }
        try {
            return doScan();
        } finally {
            running.set(false);
        }
    }

    private ScanResult doScan() {
        Map<String, Artifact> known = new HashMap<>();
        catalog.all().forEach(a -> known.put(a.getS3Key(), a));

        Set<String> seen = new HashSet<>();
        int added = 0;
        int changed = 0;
        int total = 0;
        for (S3Object object : storage.list()) {
            String key = object.key();
            if (key.endsWith("/") || ignored(key)) {
                continue;
            }
            total++;
            seen.add(key);
            String etag = object.eTag() == null ? null : object.eTag().replace("\"", "");
            long size = object.size() == null ? 0 : object.size();

            Artifact existing = known.get(key);
            if (existing == null) {
                Artifact created = discovered(key, size, etag);
                Artifact saved = catalog.save(created);
                if (props.getCatalog().isAutoApproveDiscovered()) {
                    catalog.approve(saved.getId());
                }
                analysis.analyzeAsync(saved.getId());
                added++;
            } else if (existing.isMissingFromBucket() || (etag != null && !etag.equals(existing.getEtag()))) {
                existing.setMissingFromBucket(false);
                existing.setEtag(etag);
                existing.setSizeBytes(size);
                existing.setSha256(null); // recomputed by the analysis
                existing.setAnalysisStatus(AnalysisStatus.PENDING);
                Artifact saved = catalog.save(existing);
                analysis.analyzeAsync(saved.getId());
                changed++;
            }
        }

        int missing = 0;
        for (Artifact artifact : known.values()) {
            if (!seen.contains(artifact.getS3Key()) && !artifact.isMissingFromBucket()) {
                artifact.setMissingFromBucket(true);
                catalog.save(artifact);
                missing++;
                log.warn("{} is no longer in the bucket; it will not be served", artifact.getS3Key());
            }
        }
        if (added + changed + missing > 0) {
            log.info("Bucket scan: {} new, {} changed, {} missing ({} objects)", added, changed, missing, total);
        }
        return new ScanResult(added, changed, missing, total, false);
    }

    private Artifact discovered(String key, long size, String etag) {
        String relative = relativeKey(key);
        String[] segments = relative.split("/");
        String fileName = segments[segments.length - 1];

        String toolName;
        String version;
        String os;
        String arch;
        java.util.List<String> aliases = new java.util.ArrayList<>();
        Matcher platform = segments.length == 4 ? PLATFORM.matcher(segments[2]) : null;
        if (platform != null && platform.matches()) {
            // The layout Gofer itself writes: <tool>/<version>/<os>-<arch>/<file>
            toolName = Names.normalize(segments[0]);
            version = segments[1].equals("unversioned") ? "" : segments[1];
            os = Names.normalizeOs(platform.group(1));
            arch = Names.normalizeArch(platform.group(2));
        } else {
            FileNameParser.Guess guess = FileNameParser.parse(fileName);
            // Someone put the file in a folder: the folder says which tool it is, and the name the
            // file itself suggests (apache-maven for maven/apache-maven-3.9.6-bin.tar.gz) stays findable.
            toolName = segments.length > 1 && !Names.normalize(segments[0]).isEmpty()
                    ? Names.normalize(segments[0]) : guess.toolName();
            if (!guess.toolName().equals(toolName) && !"unknown".equals(guess.toolName())) {
                aliases.add(guess.toolName());
            }
            version = guess.version();
            os = guess.os();
            arch = guess.arch();
        }

        Artifact a = new Artifact();
        a.setToolName(toolName);
        a.setAliases(aliases);
        a.setVersion(version);
        a.setOs(os);
        a.setArch(arch);
        a.setS3Key(key);
        a.setFileName(fileName);
        a.setSizeBytes(size);
        a.setEtag(etag);
        a.setSource(ArtifactSource.BUCKET_SCAN);
        a.setStatus(ArtifactStatus.DISCOVERED);
        a.setAnalysisStatus(AnalysisStatus.PENDING);
        a.setCreatedAt(Instant.now());
        return a;
    }

    private String relativeKey(String key) {
        String prefix = storage.prefix();
        return !prefix.isEmpty() && key.startsWith(prefix + "/") ? key.substring(prefix.length() + 1) : key;
    }

    private static boolean ignored(String key) {
        String name = key.substring(key.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (name.startsWith(".") || name.isEmpty()) {
            return true;
        }
        return SIDECAR_SUFFIXES.stream().anyMatch(name::endsWith);
    }
}
