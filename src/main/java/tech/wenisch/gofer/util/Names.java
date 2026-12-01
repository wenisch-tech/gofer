package tech.wenisch.gofer.util;

import java.util.Locale;

/** Normalisation of tool names, so that "Apache Maven", "apache_maven" and "apache-maven" match. */
public final class Names {

    private Names() {
    }

    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.+]+", "-");
        s = s.replaceAll("-{2,}", "-").replaceAll("^-+|-+$", "");
        return s;
    }

    /** A value that is safe to use as one S3 key segment. */
    public static String segment(String raw, String fallback) {
        String s = raw == null ? "" : raw.trim().replaceAll("[^A-Za-z0-9._+-]+", "_");
        s = s.replaceAll("^[._]+", "");
        return s.isBlank() ? fallback : s;
    }

    /** Keeps free text from agents and the AI short and free of control characters. */
    public static String clean(String raw, int maxLength) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").strip();
        return s.length() > maxLength ? s.substring(0, maxLength) : s;
    }

    public static String normalizeOs(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "", "any", "*", "all", "noarch" -> "any";
            case "linux", "gnu/linux" -> "linux";
            case "darwin", "macos", "mac", "osx", "mac os x" -> "darwin";
            case "windows", "win", "win32", "win64" -> "windows";
            default -> s;
        };
    }

    public static String normalizeArch(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "", "any", "*", "all", "noarch" -> "any";
            case "amd64", "x86_64", "x64", "x86-64" -> "amd64";
            case "arm64", "aarch64", "armv8" -> "arm64";
            case "386", "x86", "i386", "i686" -> "x86";
            case "arm", "armv7", "armv7l", "armhf" -> "arm";
            default -> s;
        };
    }
}
