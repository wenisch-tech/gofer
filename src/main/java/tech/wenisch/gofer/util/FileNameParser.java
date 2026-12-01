package tech.wenisch.gofer.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Best-effort guess of tool name, version and platform from a file name such as apache-maven-3.9.6-bin.tar.gz. */
public final class FileNameParser {

    public record Guess(String toolName, String version, String os, String arch) {
    }

    private static final Pattern EXTENSION = Pattern.compile(
            "(?i)(\\.tar\\.(gz|xz|bz2|zst)|\\.tgz|\\.txz|\\.zip|\\.jar|\\.exe|\\.msi|\\.bin|\\.run|\\.sh|\\.py|\\.pyz|\\.AppImage|\\.deb|\\.rpm|\\.pkg|\\.dmg)$");
    private static final Pattern VERSION = Pattern.compile("(?:^|[-_ ])v?(\\d+(?:\\.\\d+)+(?:[-+.][A-Za-z0-9]+)*|\\d+)(?=$|[-_ .])");
    private static final Pattern OS = Pattern.compile("(?i)(?:^|[-_.])(linux|darwin|macos|osx|mac|windows|win64|win32|win)(?=$|[-_.])");
    private static final Pattern ARCH = Pattern.compile("(?i)(?:^|[-_.])(amd64|x86_64|x64|arm64|aarch64|armv7l?|armhf|i386|i686|x86)(?=$|[-_.])");
    private static final Pattern NOISE = Pattern.compile("(?i)[-_.](bin|binary|dist|release|portable|static|musl|gnu|glibc|installer|setup|standalone|jdk|jre)(?=$|[-_.])");

    /** Words that follow the version in file names (3.9.6-bin, 1.2-linux-musl) but are not part of it. */
    private static final Pattern TRAILING_NOISE = Pattern.compile(
            "(?i)([-_.](bin|binary|dist|release|portable|static|musl|gnu|glibc|installer|setup|standalone|jdk|jre|linux|darwin|macos|windows|amd64|arm64|x86_64|x64))+$");

    private FileNameParser() {
    }

    public static Guess parse(String fileName) {
        String base = fileName == null ? "" : fileName;
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        base = EXTENSION.matcher(base).replaceFirst("");

        String os = "any";
        Matcher mo = OS.matcher(base);
        if (mo.find()) {
            os = Names.normalizeOs(mo.group(1));
            base = base.substring(0, mo.start(1)) + base.substring(mo.end(1));
        }
        String arch = "any";
        Matcher ma = ARCH.matcher(base);
        if (ma.find()) {
            arch = Names.normalizeArch(ma.group(1));
            base = base.substring(0, ma.start(1)) + base.substring(ma.end(1));
        }

        String version = "";
        String name = base;
        Matcher mv = VERSION.matcher(base);
        if (mv.find()) {
            version = TRAILING_NOISE.matcher(mv.group(1)).replaceFirst("");
            name = base.substring(0, mv.start()) + " " + base.substring(mv.end());
        }
        name = NOISE.matcher(name).replaceAll(" ");
        // A bare number left after the version is a build number (21.0.3_9), not part of the name.
        name = name.replaceAll("([-_.\\s]+\\d+)+\\s*$", "");
        name = name.replaceAll("[-_.\\s]+", "-").replaceAll("^-+|-+$", "");

        String tool = Names.normalize(name);
        if (tool.isEmpty()) {
            tool = Names.normalize(base);
        }
        if (tool.isEmpty()) {
            tool = "unknown";
        }
        return new Guess(tool, version.toLowerCase(Locale.ROOT).equals("latest") ? "" : version, os, arch);
    }
}
