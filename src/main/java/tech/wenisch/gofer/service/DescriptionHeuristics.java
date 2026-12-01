package tech.wenisch.gofer.service;

import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactKind;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A description built from facts alone. Used when the AI is off, and as the starting point when it is on. */
public final class DescriptionHeuristics {

    private DescriptionHeuristics() {
    }

    public static Description describe(Artifact a, ArtifactInspector.Inspection ins) {
        String display = a.getDisplayName() != null && !a.getDisplayName().isBlank()
                ? a.getDisplayName() : titleCase(a.getToolName());
        StringBuilder summary = new StringBuilder(display);
        if (a.getVersion() != null && !a.getVersion().isBlank()) {
            summary.append(' ').append(a.getVersion());
        }
        summary.append(" (").append(kindLabel(ins.kind())).append(", ")
                .append(a.getOs()).append('/').append(a.getArch()).append(')');
        if (!ins.executables().isEmpty()) {
            summary.append(". Provides: ").append(String.join(", ", ins.executables().stream().limit(8).toList()));
        }

        List<String> capabilities = new ArrayList<>();
        ins.executables().stream().limit(20).forEach(e -> capabilities.add("Provides the '" + e + "' command"));

        List<String> aliases = new ArrayList<>();
        ins.executables().stream()
                .filter(e -> !e.equalsIgnoreCase(a.getToolName()) && e.matches("[A-Za-z0-9._+-]{2,40}"))
                .limit(8)
                .forEach(aliases::add);

        return new Description(display, summary.toString(), capabilities, aliases, usage(a, ins), List.of());
    }

    static String usage(Artifact a, ArtifactInspector.Inspection ins) {
        String file = a.getFileName();
        String dir = "$HOME/tools/" + a.getToolName();
        String bin = ins.topLevelDirectory() != null && !ins.executables().isEmpty()
                ? dir + "/" + ins.topLevelDirectory() + "/bin"
                : dir;
        return switch (ins.kind()) {
            case ELF, MACHO, SCRIPT -> "chmod +x ./" + file + "\n./" + file + " --version";
            case PE -> file + " --version";
            case JAR -> "java -jar " + file + " --help";
            case TAR_GZ -> "mkdir -p " + dir + " && tar -xzf " + file + " -C " + dir
                    + "\nexport PATH=\"" + bin + ":$PATH\"";
            case TAR_XZ -> "mkdir -p " + dir + " && tar -xJf " + file + " -C " + dir
                    + "\nexport PATH=\"" + bin + ":$PATH\"";
            case ZIP -> "mkdir -p " + dir + " && unzip -q " + file + " -d " + dir
                    + "\nexport PATH=\"" + bin + ":$PATH\"";
            case UNKNOWN -> "Download " + file + " and make it executable or unpack it, depending on its type.";
        };
    }

    private static String kindLabel(ArtifactKind kind) {
        return switch (kind) {
            case ELF -> "Linux executable";
            case MACHO -> "macOS executable";
            case PE -> "Windows executable";
            case SCRIPT -> "script";
            case TAR_GZ -> "tar.gz archive";
            case TAR_XZ -> "tar.xz archive";
            case ZIP -> "zip archive";
            case JAR -> "Java archive";
            case UNKNOWN -> "file";
        };
    }

    private static String titleCase(String slug) {
        if (slug == null || slug.isBlank()) {
            return "Unknown";
        }
        if (slug.length() <= 2) {
            return slug; // jq, yq, gh, uv: brand names that are written in lower case
        }
        StringBuilder sb = new StringBuilder();
        for (String part : slug.split("-")) {
            if (part.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(part.substring(0, 1).toUpperCase(Locale.ROOT)).append(part.substring(1));
        }
        return sb.toString();
    }
}
