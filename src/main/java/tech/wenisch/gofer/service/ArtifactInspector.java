package tech.wenisch.gofer.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.springframework.stereotype.Component;
import tech.wenisch.gofer.entity.ArtifactKind;
import tech.wenisch.gofer.util.FileNameParser;
import tech.wenisch.gofer.util.LimitedInputStream;
import tech.wenisch.gofer.util.Names;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Looks at a file without any AI: magic bytes tell what it is and which platform it targets, and
 * archives are listed so descriptions can mention what they contain.
 */
@Slf4j
@Component
public class ArtifactInspector {

    static final int HEAD_BYTES = 64 * 1024;
    private static final int MAX_ENTRIES = 500;
    private static final long MAX_ARCHIVE_BYTES = 256L * 1024 * 1024;

    /** Opens a fresh stream over the file's content each time it is called. */
    @FunctionalInterface
    public interface Source {
        InputStream open() throws IOException;
    }

    public record Inspection(ArtifactKind kind, String os, String arch, String shebang,
                             String topLevelDirectory, List<String> executables, List<String> entries,
                             boolean truncated) {

        public static Inspection unknown() {
            return new Inspection(ArtifactKind.UNKNOWN, "any", "any", null, null, List.of(), List.of(), false);
        }
    }

    public Inspection inspect(String fileName, Source source) {
        byte[] head;
        try (InputStream in = source.open()) {
            head = in.readNBytes(HEAD_BYTES);
        } catch (IOException e) {
            log.debug("Cannot read {}: {}", fileName, e.getMessage());
            return Inspection.unknown();
        }
        FileNameParser.Guess guess = FileNameParser.parse(fileName);
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);

        if (isElf(head)) {
            return new Inspection(ArtifactKind.ELF, "linux", elfArch(head), null, null, List.of(), List.of(), false);
        }
        if (isMachO(head)) {
            return new Inspection(ArtifactKind.MACHO, "darwin", machoArch(head), null, null, List.of(), List.of(), false);
        }
        if (isPe(head)) {
            return new Inspection(ArtifactKind.PE, "windows", peArch(head), null, null, List.of(), List.of(), false);
        }
        if (head.length >= 2 && head[0] == '#' && head[1] == '!') {
            return new Inspection(ArtifactKind.SCRIPT, "any", "any", firstLine(head), null, List.of(), List.of(), false);
        }
        if (head.length >= 2 && (head[0] & 0xFF) == 0x1F && (head[1] & 0xFF) == 0x8B) {
            return archive(ArtifactKind.TAR_GZ, guess, source, true);
        }
        if (head.length >= 6 && (head[0] & 0xFF) == 0xFD && head[1] == '7' && head[2] == 'z' && head[3] == 'X'
                && head[4] == 'Z') {
            // Listing xz needs an extra library; the kind and the platform from the name are still useful.
            return new Inspection(ArtifactKind.TAR_XZ, guess.os(), guess.arch(), null, null, List.of(), List.of(), false);
        }
        if (head.length >= 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4) {
            ArtifactKind kind = lower.endsWith(".jar") ? ArtifactKind.JAR : ArtifactKind.ZIP;
            return archive(kind, guess, source, false);
        }
        return new Inspection(ArtifactKind.UNKNOWN, guess.os(), guess.arch(), null, null, List.of(), List.of(), false);
    }

    private Inspection archive(ArtifactKind kind, FileNameParser.Guess guess, Source source, boolean tarGz) {
        List<String> entries = new ArrayList<>();
        Set<String> executables = new LinkedHashSet<>();
        String top = null;
        boolean topConsistent = true;
        boolean truncated = false;
        boolean hasManifest = false;
        try (InputStream raw = new BufferedInputStream(source.open());
             InputStream limited = new LimitedInputStream(raw, MAX_ARCHIVE_BYTES)) {
            if (tarGz) {
                try (TarArchiveInputStream tar = new TarArchiveInputStream(new GzipCompressorInputStream(limited))) {
                    TarArchiveEntry entry;
                    while ((entry = tar.getNextEntry()) != null) {
                        if (entries.size() >= MAX_ENTRIES) {
                            truncated = true;
                            break;
                        }
                        String name = entry.getName();
                        entries.add(name);
                        String first = firstSegment(name);
                        if (top == null) {
                            top = first;
                        } else if (!top.equals(first)) {
                            topConsistent = false;
                        }
                        if (!entry.isDirectory() && (entry.getMode() & 0111) != 0 && isBinPath(name)) {
                            executables.add(baseName(name));
                        }
                    }
                }
            } else {
                try (ZipArchiveInputStream zip = new ZipArchiveInputStream(limited)) {
                    ArchiveEntry entry;
                    while ((entry = zip.getNextEntry()) != null) {
                        if (entries.size() >= MAX_ENTRIES) {
                            truncated = true;
                            break;
                        }
                        String name = entry.getName();
                        entries.add(name);
                        if ("META-INF/MANIFEST.MF".equalsIgnoreCase(name)) {
                            hasManifest = true;
                        }
                        String first = firstSegment(name);
                        if (top == null) {
                            top = first;
                        } else if (!top.equals(first)) {
                            topConsistent = false;
                        }
                        if (!entry.isDirectory() && isBinPath(name)) {
                            executables.add(baseName(name));
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // A truncated or odd archive is not an error; we just know less about it.
            log.debug("Cannot list archive: {}", e.getMessage());
            truncated = true;
        }
        ArtifactKind finalKind = kind == ArtifactKind.ZIP && hasManifest && entries.stream()
                .anyMatch(e -> e.endsWith(".class")) ? ArtifactKind.JAR : kind;
        String os = guess.os();
        String arch = guess.arch();
        if (finalKind == ArtifactKind.JAR) {
            os = "any";
            arch = "any";
        }
        return new Inspection(finalKind, os, arch, null, topConsistent ? top : null,
                List.copyOf(executables), List.copyOf(entries.stream().limit(60).toList()), truncated);
    }

    // ── Magic bytes ─────────────────────────────────────────────────────────────────────────────

    private static boolean isElf(byte[] b) {
        return b.length >= 20 && b[0] == 0x7F && b[1] == 'E' && b[2] == 'L' && b[3] == 'F';
    }

    private static String elfArch(byte[] b) {
        boolean little = b[5] != 2;
        int machine = little ? (b[18] & 0xFF) | ((b[19] & 0xFF) << 8) : ((b[18] & 0xFF) << 8) | (b[19] & 0xFF);
        return switch (machine) {
            case 0x3E -> "amd64";
            case 0xB7 -> "arm64";
            case 0x03 -> "x86";
            case 0x28 -> "arm";
            default -> "any";
        };
    }

    private static boolean isMachO(byte[] b) {
        if (b.length < 8) {
            return false;
        }
        int m = ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
        return m == 0xFEEDFACF || m == 0xCFFAEDFE || m == 0xFEEDFACE || m == 0xCEFAEDFE
                || (m == 0xCAFEBABE && b.length > 8 && (b[4] & 0xFF) == 0 && b[7] > 0 && b[7] < 30
                && (b[4] | b[5] | b[6]) == 0 /* fat header with a small arch count */);
    }

    private static String machoArch(byte[] b) {
        int m = ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
        if (m == 0xCAFEBABE) {
            return "any"; // universal binary
        }
        boolean little = m == 0xCFFAEDFE || m == 0xCEFAEDFE;
        int cpu = little
                ? (b[4] & 0xFF) | ((b[5] & 0xFF) << 8) | ((b[6] & 0xFF) << 16) | ((b[7] & 0xFF) << 24)
                : ((b[4] & 0xFF) << 24) | ((b[5] & 0xFF) << 16) | ((b[6] & 0xFF) << 8) | (b[7] & 0xFF);
        return switch (cpu) {
            case 0x01000007 -> "amd64";
            case 0x0100000C -> "arm64";
            default -> "any";
        };
    }

    private static boolean isPe(byte[] b) {
        if (b.length < 0x40 || b[0] != 'M' || b[1] != 'Z') {
            return false;
        }
        int pe = (b[0x3C] & 0xFF) | ((b[0x3D] & 0xFF) << 8) | ((b[0x3E] & 0xFF) << 16) | ((b[0x3F] & 0xFF) << 24);
        return pe > 0 && pe + 6 < b.length && b[pe] == 'P' && b[pe + 1] == 'E' && b[pe + 2] == 0 && b[pe + 3] == 0;
    }

    private static String peArch(byte[] b) {
        int pe = (b[0x3C] & 0xFF) | ((b[0x3D] & 0xFF) << 8) | ((b[0x3E] & 0xFF) << 16) | ((b[0x3F] & 0xFF) << 24);
        int machine = (b[pe + 4] & 0xFF) | ((b[pe + 5] & 0xFF) << 8);
        return switch (machine) {
            case 0x8664 -> "amd64";
            case 0xAA64 -> "arm64";
            case 0x14C -> "x86";
            default -> "any";
        };
    }

    private static String firstLine(byte[] b) {
        int end = 0;
        while (end < b.length && end < 200 && b[end] != '\n' && b[end] != '\r') {
            end++;
        }
        return Names.clean(new String(b, 0, end, StandardCharsets.UTF_8), 200);
    }

    // ── Archive helpers ─────────────────────────────────────────────────────────────────────────

    private static String firstSegment(String path) {
        String p = path.startsWith("./") ? path.substring(2) : path;
        int slash = p.indexOf('/');
        return slash < 0 ? p : p.substring(0, slash);
    }

    private static String baseName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static boolean isBinPath(String path) {
        return path.contains("/bin/") || path.startsWith("bin/");
    }
}
