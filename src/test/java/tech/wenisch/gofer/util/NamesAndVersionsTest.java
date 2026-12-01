package tech.wenisch.gofer.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class NamesAndVersionsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Apache Maven | apache-maven",
            "  apache_maven  | apache-maven",
            "Python 3.12 | python-3.12",
            "--jq-- | jq",
            "C++ | c++",
    })
    void normalizesNames(String raw, String expected) {
        assertThat(Names.normalize(raw)).isEqualTo(expected);
    }

    @Test
    void normalizesPlatforms() {
        assertThat(Names.normalizeOs("macOS")).isEqualTo("darwin");
        assertThat(Names.normalizeOs("Win64")).isEqualTo("windows");
        assertThat(Names.normalizeOs(null)).isEqualTo("any");
        assertThat(Names.normalizeArch("x86_64")).isEqualTo("amd64");
        assertThat(Names.normalizeArch("aarch64")).isEqualTo("arm64");
        assertThat(Names.normalizeArch("")).isEqualTo("any");
    }

    @Test
    void cleansFreeTextFromAgentsAndModels() {
        assertThat(Names.clean("hello\u0000 \u001b[31mworld", 100)).doesNotContain("\u0000", "\u001b");
        assertThat(Names.clean("x".repeat(50), 10)).hasSize(10);
        assertThat(Names.clean(null, 10)).isNull();
        assertThat(Names.clean("line1\nline2", 100)).contains("\n");
    }

    @Test
    void keepsPathSegmentsSafe() {
        assertThat(Names.segment("../../etc/passwd", "x")).doesNotContain("/").doesNotStartWith(".");
        assertThat(Names.segment("  ", "fallback")).isEqualTo("fallback");
        assertThat(Names.segment("jq-1.7.1 (copy).bin", "x")).isEqualTo("jq-1.7.1_copy_.bin");
    }

    @Test
    void ordersVersionsNaturally() {
        assertThat(Versions.compare("3.10", "3.9")).isPositive();
        assertThat(Versions.compare("1.0", "1.0.0")).isNegative();
        assertThat(Versions.compare("2.0.0", "2.0.0-rc1")).isPositive();
        assertThat(Versions.compare("17.0.9", "17.0.9")).isZero();
        assertThat(Versions.compare("1.7.1", "1.8.2")).isNegative();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "- | 3.9.6 | true",
            "latest | 3.9.6 | true",
            "17 | 17.0.9 | true",
            "17 | 170.1 | false",
            "3.9 | 3.9.6 | true",
            "3.9 | 3.10.0 | false",
            ">=3.8 | 3.9.6 | true",
            ">=3.8 | 3.7.9 | false",
            ">3.9 | 3.9 | false",
            "<4 | 3.9.6 | true",
            "~3.9 | 3.9.6 | true",
            "v1.7 | 1.7.1 | true",
            "== 21 | 21.0.3 | true",
    })
    void matchesVersionConstraints(String constraint, String version, boolean expected) {
        assertThat(Versions.matches(constraint, version)).isEqualTo(expected);
    }
}
