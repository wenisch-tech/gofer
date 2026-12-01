package tech.wenisch.gofer.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AiAnalysisSanitizeTest {

    private final Description fallback = new Description("Fallback", "fallback summary", List.of(), List.of(),
            "fallback usage", List.of());

    @Test
    void trimsAndNormalisesWhatTheModelReturns() {
        Description raw = new Description("  Apache Maven  ", "Builds\u0000 Java projects.",
                List.of("Build", "", "Build", "Test"), List.of("MVN", "Apache Maven"), "mvn -v\u001b[0m",
                List.of("java>=17"));
        Description d = AiAnalysis.sanitize(raw, fallback);
        assertThat(d.displayName()).isEqualTo("Apache Maven");
        assertThat(d.summary()).doesNotContain("\u0000");
        assertThat(d.capabilities()).containsExactly("Build", "Test");
        assertThat(d.aliases()).as("normalised like tool names").containsExactly("mvn", "apache-maven");
        assertThat(d.usage()).doesNotContain("\u001b");
        assertThat(d.requires()).containsExactly("java>=17");
    }

    @Test
    void fallsBackWhereTheModelLeftGaps() {
        Description d = AiAnalysis.sanitize(new Description(null, " ", null, null, "", null), fallback);
        assertThat(d.displayName()).isEqualTo("Fallback");
        assertThat(d.summary()).isEqualTo("fallback summary");
        assertThat(d.usage()).isEqualTo("fallback usage");
    }

    @Test
    void capsHugeOutput() {
        List<String> many = java.util.stream.IntStream.range(0, 100).mapToObj(i -> "capability " + i).toList();
        Description d = AiAnalysis.sanitize(new Description("x", "y".repeat(5000), many, List.of(), "u".repeat(9000),
                List.of()), fallback);
        assertThat(d.summary()).hasSizeLessThanOrEqualTo(1000);
        assertThat(d.capabilities()).hasSize(12);
        assertThat(d.usage()).hasSizeLessThanOrEqualTo(3000);
    }

    /** The sanitiser is package-private in the service; this alias keeps the test readable. */
    private static final class AiAnalysis {
        static Description sanitize(Description raw, Description fallback) {
            return AiAnalysisService.sanitize(raw, fallback);
        }
    }
}
