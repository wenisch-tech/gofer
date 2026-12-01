package tech.wenisch.gofer.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tech.wenisch.gofer.config.GoferProperties;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Signs download URLs so an agent can fetch a binary with plain curl. The signature covers the
 * artifact, expiry, agent, channel and request, so a link cannot be reused for anything else.
 */
@Slf4j
@Component
public class UrlSigner {

    private final byte[] key;

    public UrlSigner(GoferProperties props, @Value("${app.data-dir:./data}") String dataDir) {
        this.key = resolveKey(props.getSigningKey(), Path.of(dataDir, "signing.key"));
    }

    public String sign(long artifactId, long expiresEpochSeconds, long agentId, String channel, long requestId) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                mac(payload(artifactId, expiresEpochSeconds, agentId, channel, requestId)));
    }

    public boolean verify(long artifactId, long expiresEpochSeconds, long agentId, String channel, long requestId,
                          String signature, long nowEpochSeconds) {
        if (signature == null || expiresEpochSeconds < nowEpochSeconds) {
            return false;
        }
        byte[] expected = Base64.getUrlEncoder().withoutPadding().encodeToString(
                mac(payload(artifactId, expiresEpochSeconds, agentId, channel, requestId)))
                .getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
    }

    private static String payload(long artifactId, long exp, long agentId, String channel, long requestId) {
        return artifactId + "|" + exp + "|" + agentId + "|" + channel + "|" + requestId;
    }

    private byte[] mac(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot sign download URL", e);
        }
    }

    private static byte[] resolveKey(String configured, Path file) {
        if (configured != null && !configured.isBlank()) {
            return configured.getBytes(StandardCharsets.UTF_8);
        }
        try {
            if (Files.exists(file)) {
                return Base64.getDecoder().decode(Files.readString(file).trim());
            }
            byte[] generated = new byte[32];
            new SecureRandom().nextBytes(generated);
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, Base64.getEncoder().encodeToString(generated));
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // not a POSIX file system
            }
            log.info("Generated a download signing key at {}", file);
            return generated;
        } catch (IOException e) {
            // Without a place to persist it the key only lives as long as this process, which
            // merely invalidates links handed out earlier after a restart.
            log.warn("Cannot persist the download signing key ({}); using a temporary one. "
                    + "Set GOFER_SIGNING_KEY or mount a writable data directory.", e.getMessage());
            byte[] generated = new byte[32];
            new SecureRandom().nextBytes(generated);
            return generated;
        }
    }
}
