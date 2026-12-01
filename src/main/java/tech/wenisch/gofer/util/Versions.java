package tech.wenisch.gofer.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Just enough version handling for "give me java 17" or "maven >= 3.8". */
public final class Versions {

    private static final Pattern PART = Pattern.compile("\\d+|[A-Za-z]+");

    private Versions() {
    }

    /** Natural ordering: 3.10 is newer than 3.9, and a release is newer than its pre-release. */
    public static int compare(String a, String b) {
        Matcher ma = PART.matcher(a == null ? "" : a);
        Matcher mb = PART.matcher(b == null ? "" : b);
        while (true) {
            boolean ha = ma.find();
            boolean hb = mb.find();
            if (!ha && !hb) {
                return 0;
            }
            if (!ha) {
                return isNumber(mb.group()) ? -1 : 1;
            }
            if (!hb) {
                return isNumber(ma.group()) ? 1 : -1;
            }
            String pa = ma.group();
            String pb = mb.group();
            boolean na = isNumber(pa);
            boolean nb = isNumber(pb);
            int c;
            if (na && nb) {
                c = new java.math.BigInteger(pa).compareTo(new java.math.BigInteger(pb));
            } else if (na) {
                c = 1;
            } else if (nb) {
                c = -1;
            } else {
                c = pa.compareToIgnoreCase(pb);
            }
            if (c != 0) {
                return c;
            }
        }
    }

    /**
     * Does {@code version} satisfy {@code constraint}? A blank constraint accepts everything, a bare
     * version is a prefix match ("17" accepts "17.0.9"), and {@code >=}, {@code >}, {@code <=},
     * {@code <}, {@code ~} and {@code ^} behave as expected.
     */
    public static boolean matches(String constraint, String version) {
        if (constraint == null || constraint.isBlank() || "latest".equalsIgnoreCase(constraint.trim())
                || "*".equals(constraint.trim())) {
            return true;
        }
        String c = constraint.trim();
        String v = version == null ? "" : version.trim();
        if (c.startsWith(">=")) {
            return compare(v, strip(c.substring(2))) >= 0;
        }
        if (c.startsWith("<=")) {
            return compare(v, strip(c.substring(2))) <= 0;
        }
        if (c.startsWith(">")) {
            return compare(v, strip(c.substring(1))) > 0;
        }
        if (c.startsWith("<")) {
            return compare(v, strip(c.substring(1))) < 0;
        }
        if (c.startsWith("~") || c.startsWith("^") || c.startsWith("=")) {
            c = c.substring(c.startsWith("=") && c.startsWith("==") ? 2 : 1);
        }
        return prefixMatch(strip(c), strip(v));
    }

    private static boolean prefixMatch(String wanted, String actual) {
        if (wanted.isEmpty()) {
            return true;
        }
        return actual.equals(wanted) || actual.startsWith(wanted + ".") || actual.startsWith(wanted + "-")
                || actual.startsWith(wanted + "+") || actual.startsWith(wanted + "_");
    }

    private static String strip(String s) {
        String t = s.trim();
        if (t.startsWith("v") || t.startsWith("V")) {
            t = t.substring(1);
        }
        return t;
    }

    private static boolean isNumber(String s) {
        return !s.isEmpty() && Character.isDigit(s.charAt(0));
    }
}
