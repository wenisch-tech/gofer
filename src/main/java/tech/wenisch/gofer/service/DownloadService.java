package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriUtils;
import tech.wenisch.gofer.config.GoferProperties;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.DownloadChannel;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;

/** Builds signed download links and the instructions that go with them. */
@Service
@RequiredArgsConstructor
public class DownloadService {

    private final GoferProperties props;
    private final UrlSigner signer;
    private final Clock clock;

    /**
     * @param detectedBaseUrl the origin the current call came in on, used unless {@code gofer.public-url} is set
     */
    public DownloadInstructions instructions(Artifact artifact, Agent agent, DownloadChannel channel,
                                             Long requestId, String detectedBaseUrl) {
        Instant now = clock.instant();
        Instant expires = now.plus(props.getDownloadUrlTtl());
        long agentId = agent == null ? 0 : agent.getId();
        long reqId = requestId == null ? 0 : requestId;
        String signature = signer.sign(artifact.getId(), expires.getEpochSecond(), agentId, channel.name(), reqId);

        String url = baseUrl(detectedBaseUrl) + "/dl/" + artifact.getId() + "/"
                + UriUtils.encodePathSegment(artifact.getFileName(), StandardCharsets.UTF_8)
                + "?exp=" + expires.getEpochSecond() + "&a=" + agentId + "&c=" + channel.name()
                + "&r=" + reqId + "&sig=" + signature;

        String file = shellQuote(artifact.getFileName());
        StringBuilder curl = new StringBuilder("curl -fSL -o ").append(file).append(" '").append(url).append("'");
        if (artifact.getSha256() != null && !artifact.getSha256().isBlank()) {
            curl.append(" && echo '").append(artifact.getSha256()).append("  ")
                    .append(artifact.getFileName().replace("'", "")).append("' | sha256sum -c -");
        }
        return new DownloadInstructions(artifact.getId(), artifact.getToolName(), artifact.getVersion(),
                artifact.getOs(), artifact.getArch(), artifact.getFileName(), artifact.getSizeBytes(),
                artifact.getSha256(), url, expires, curl.toString(), artifact.getSummary(), artifact.getUsage(),
                artifact.getRequires());
    }

    public boolean verify(long artifactId, long exp, long agentId, String channel, long requestId, String sig) {
        return signer.verify(artifactId, exp, agentId, channel, requestId, sig, clock.instant().getEpochSecond());
    }

    String baseUrl(String detected) {
        String configured = props.getPublicUrl();
        String base = configured != null && !configured.isBlank() ? configured : detected;
        if (base == null) {
            base = "";
        }
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private static String shellQuote(String s) {
        return s.matches("[A-Za-z0-9._+-]+") ? s : "'" + s.replace("'", "'\\''") + "'";
    }
}
