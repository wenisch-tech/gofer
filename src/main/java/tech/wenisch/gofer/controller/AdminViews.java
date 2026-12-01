package tech.wenisch.gofer.controller;

import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.BinaryRequest;

import java.time.Instant;
import java.util.List;

/** The JSON shapes the admin pages read. Entities never leave the service layer. */
public final class AdminViews {

    private AdminViews() {
    }

    public record ArtifactRef(Long id, String toolName, String version, String os, String arch) {
        static ArtifactRef of(Artifact a) {
            return a == null ? null : new ArtifactRef(a.getId(), a.getToolName(), a.getVersion(), a.getOs(), a.getArch());
        }
    }

    public record ArtifactView(Long id, String toolName, String displayName, String version, String os, String arch,
                               String fileName, long sizeBytes, String sha256, String kind, List<String> aliases,
                               String status, String source, String summary, List<String> capabilities,
                               String usage, List<String> requires, String analysisStatus, String analysisError,
                               Instant analyzedAt, boolean locked, boolean missing, Instant createdAt,
                               Instant approvedAt, long downloads) {
        static ArtifactView of(Artifact a, long downloads) {
            return new ArtifactView(a.getId(), a.getToolName(), a.getDisplayName(), a.getVersion(), a.getOs(),
                    a.getArch(), a.getFileName(), a.getSizeBytes(), a.getSha256(), a.getKind().name(),
                    a.getAliases(), a.getStatus().name(), a.getSource() == null ? null : a.getSource().name(),
                    a.getSummary(), a.getCapabilities(), a.getUsage(), a.getRequires(),
                    a.getAnalysisStatus() == null ? null : a.getAnalysisStatus().name(), a.getAnalysisError(),
                    a.getAnalyzedAt(), a.isDescriptionLockedByAdmin(), a.isMissingFromBucket(), a.getCreatedAt(),
                    a.getApprovedAt(), downloads);
        }
    }

    public record RequestView(Long id, Long agentId, String agent, String name, String version, String os,
                              String arch, String reason, int count, String status, Instant createdAt,
                              Instant updatedAt, Instant resolvedAt, String resolvedBy, String adminNote,
                              ArtifactRef artifact) {
        static RequestView of(BinaryRequest r) {
            return new RequestView(r.getId(), r.getAgent().getId(), r.getAgent().getName(), r.getRequestedName(),
                    r.getVersionConstraint(), r.getOs(), r.getArch(), r.getReason(), r.getRequestCount(),
                    r.getStatus().name(), r.getCreatedAt(), r.getUpdatedAt(), r.getResolvedAt(), r.getResolvedBy(),
                    r.getAdminNote(), ArtifactRef.of(r.getArtifact()));
        }
    }

    /** All pending requests for one tool name, with the approved artifacts that might answer them. */
    public record RequestGroup(String name, long asks, Instant oldest, List<RequestView> requests,
                               List<ArtifactRef> suggestions) {
    }

    public record RequestsResponse(List<RequestGroup> pending, List<RequestView> history) {
    }

    public record AgentView(Long id, String name, String description, String tokenPrefix, boolean enabled,
                            Instant createdAt, Instant lastSeenAt, long downloads, long openRequests) {
        static AgentView of(Agent a, long downloads, long openRequests) {
            return new AgentView(a.getId(), a.getName(), a.getDescription(), a.getTokenPrefix(), a.isEnabled(),
                    a.getCreatedAt(), a.getLastSeenAt(), downloads, openRequests);
        }
    }

    public record IssuedAgent(AgentView agent, String token) {
    }

    public record DownloadView(Long id, Instant startedAt, String agent, String tool, String version, String os,
                               String arch, String fileName, String channel, String outcome, long bytes,
                               long durationMs, String remote) {
    }

    public record Status(boolean s3Reachable, String bucket, String prefix, boolean aiEnabled, boolean aiAvailable,
                         String publicUrl, String mcpUrl, String a2aUrl, String agentCardUrl, List<String> tools,
                         long pending, boolean insecureTls) {
    }
}
