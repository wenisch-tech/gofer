package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tech.wenisch.gofer.entity.AnalysisStatus;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactSource;
import tech.wenisch.gofer.entity.ArtifactStatus;
import tech.wenisch.gofer.util.FileNameParser;
import tech.wenisch.gofer.util.Names;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

/** Puts an uploaded file into the bucket and the catalog. Not transactional: it moves a lot of bytes. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArtifactUploadService {

    private final S3Storage storage;
    private final CatalogService catalog;
    private final RequestService requests;
    private final ArtifactAnalysisService analysis;

    public record Upload(MultipartFile file, String toolName, String displayName, String version, String os,
                         String arch, boolean approve, List<Long> fulfillRequestIds, String admin) {
    }

    public Artifact upload(Upload in) throws IOException {
        MultipartFile file = in.file();
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Choose a file to upload");
        }
        String fileName = Names.segment(stripPath(file.getOriginalFilename()), "binary");
        FileNameParser.Guess guess = FileNameParser.parse(fileName);

        String toolName = blank(in.toolName()) ? guess.toolName() : Names.normalize(in.toolName());
        String version = blank(in.version()) ? guess.version() : Names.clean(in.version(), 100);
        String os = blank(in.os()) ? guess.os() : Names.normalizeOs(in.os());
        String arch = blank(in.arch()) ? guess.arch() : Names.normalizeArch(in.arch());
        if (toolName.isBlank()) {
            throw new IllegalArgumentException("Give the tool a name");
        }

        Path temp = Files.createTempFile("gofer-upload-", ".part");
        try {
            // transferTo moves the multipart temp file when it can, so a large upload is not written twice.
            file.transferTo(temp);
            long size = Files.size(temp);
            String sha256 = sha256Of(temp);

            String key = storage.keyFor(toolName, version == null ? "" : version, os, arch, fileName);
            String contentType = file.getContentType() == null ? "application/octet-stream" : file.getContentType();
            String etag = storage.upload(key, temp, size, contentType);

            Artifact artifact = catalog.all().stream().filter(a -> a.getS3Key().equals(key)).findFirst()
                    .orElseGet(Artifact::new);
            boolean isNew = artifact.getId() == null;
            artifact.setToolName(toolName);
            if (!blank(in.displayName())) {
                artifact.setDisplayName(Names.clean(in.displayName(), 200));
            }
            artifact.setVersion(version == null ? "" : version);
            artifact.setOs(os);
            artifact.setArch(arch);
            artifact.setS3Key(key);
            artifact.setFileName(fileName);
            artifact.setSizeBytes(size);
            artifact.setSha256(sha256);
            artifact.setEtag(etag);
            artifact.setSource(ArtifactSource.UPLOAD);
            artifact.setMissingFromBucket(false);
            artifact.setAnalysisStatus(AnalysisStatus.PENDING);
            if (isNew) {
                artifact.setCreatedAt(Instant.now());
            }
            if (isNew) {
                artifact.setStatus(ArtifactStatus.DISCOVERED);
            }
            Artifact saved = catalog.save(artifact);
            log.info("Stored {} ({} bytes) as {}", fileName, size, key);

            // The requests the admin picked are answered first, so they are credited to the admin; approving
            // afterwards lets the catalog answer any other request that the new binary also satisfies.
            if (in.fulfillRequestIds() != null) {
                for (Long requestId : in.fulfillRequestIds()) {
                    requests.fulfill(requestId, saved.getId(), in.admin());
                }
            }
            if (in.approve()) {
                saved = catalog.approve(saved.getId());
            }
            analysis.analyzeAsync(saved.getId());
            return saved;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Removes the file from the bucket and the catalog. */
    public void delete(Long artifactId) {
        Artifact artifact = catalog.find(artifactId)
                .orElseThrow(() -> new IllegalArgumentException("No artifact with id " + artifactId));
        try {
            storage.delete(artifact.getS3Key());
        } catch (RuntimeException e) {
            log.warn("Could not delete {} from the bucket: {}", artifact.getS3Key(), e.getMessage());
        }
        catalog.delete(artifactId);
    }

    private static String stripPath(String name) {
        if (name == null) {
            return null;
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return slash >= 0 ? name.substring(slash + 1) : name;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String sha256Of(Path file) throws IOException {
        MessageDigest digest = sha256Digest();
        try (InputStream raw = Files.newInputStream(file);
             DigestInputStream hashing = new DigestInputStream(raw, digest)) {
            byte[] buffer = new byte[256 * 1024];
            while (hashing.read(buffer) >= 0) {
                // reading is the point: the digest is updated as the bytes pass through
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
