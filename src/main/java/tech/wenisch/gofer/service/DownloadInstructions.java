package tech.wenisch.gofer.service;

import java.time.Instant;
import java.util.List;

/** Everything an agent needs to fetch and use one binary. */
public record DownloadInstructions(Long artifactId, String toolName, String version, String os, String arch,
                                   String fileName, long sizeBytes, String sha256, String url, Instant expiresAt,
                                   String curl, String summary, String usage, List<String> requires) {

    /** Plain text for MCP and A2A responses. */
    public String toText() {
        StringBuilder sb = new StringBuilder();
        sb.append(toolName);
        if (version != null && !version.isBlank()) {
            sb.append(' ').append(version);
        }
        sb.append(" (").append(os).append('/').append(arch).append(", ").append(humanSize(sizeBytes)).append(")\n");
        if (summary != null && !summary.isBlank()) {
            sb.append(summary).append('\n');
        }
        sb.append("\nDownload (link valid until ").append(expiresAt).append("):\n").append(curl).append('\n');
        if (sha256 != null && !sha256.isBlank()) {
            sb.append("\nSHA-256: ").append(sha256).append('\n');
        }
        if (usage != null && !usage.isBlank()) {
            sb.append("\nUsage:\n").append(usage).append('\n');
        }
        if (requires != null && !requires.isEmpty()) {
            sb.append("\nRequires (request these too if missing): ").append(String.join(", ", requires)).append('\n');
        }
        return sb.toString();
    }

    static String humanSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(java.util.Locale.US, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format(java.util.Locale.US, "%.1f MB", mb);
        }
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0);
    }
}
