package tech.wenisch.gofer.a2a;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class A2aIntentTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "maven | maven | - | - | -",
            "I need maven 3.9 for linux | maven | 3.9 | linux | -",
            "please get me the jq >=1.6 on arm64 | jq | >=1.6 | - | arm64",
            "Download Python 3.12.1, windows. | Python | 3.12.1 | windows | -",
            "can you provide git | git | - | - | -",
    })
    void readsRequestsFromPlainText(String text, String name, String version, String os, String arch) {
        A2aService.Intent i = A2aService.fromText(text);
        assertThat(i.action()).isEqualTo("request");
        assertThat(i.name()).isEqualTo(name);
        assertThat(i.version()).isEqualTo(version);
        assertThat(i.os()).isEqualTo(os);
        assertThat(i.arch()).isEqualTo(arch);
    }

    @Test
    void recognisesSearchAndList() {
        assertThat(A2aService.fromText("search java").action()).isEqualTo("search");
        assertThat(A2aService.fromText("search java").query()).isEqualTo("java");
        assertThat(A2aService.fromText("list").action()).isEqualTo("search");
        assertThat(A2aService.fromText("list").query()).isEmpty();
    }

    @Test
    void emptyTextAsksForNothing() {
        assertThat(A2aService.fromText("  ").name()).isNull();
        assertThat(A2aService.fromText(null).name()).isNull();
    }

    @Test
    void prefersTheStructuredPartOverText() {
        Map<String, Object> message = Map.of("parts", List.of(
                Map.of("kind", "text", "text", "run the unit tests"),
                Map.of("kind", "data", "data", Map.of("name", "maven", "version", "3.9", "os", "linux"))));
        A2aService.Intent i = A2aService.intentOf(message);
        assertThat(i.name()).isEqualTo("maven");
        assertThat(i.version()).isEqualTo("3.9");
        assertThat(i.reason()).as("the text becomes the reason").isEqualTo("run the unit tests");
    }

    @Test
    void acceptsSeveralNamesForTheTool() {
        for (String key : List.of("name", "tool", "binary")) {
            Map<String, Object> message = Map.of("parts", List.of(Map.of("kind", "data", "data", Map.of(key, "jq"))));
            assertThat(A2aService.intentOf(message).name()).as(key).isEqualTo("jq");
        }
    }

    @Test
    void readsSearchFromDataParts() {
        Map<String, Object> message = Map.of("parts", List.of(
                Map.of("kind", "data", "data", Map.of("action", "search", "query", "py"))));
        A2aService.Intent i = A2aService.intentOf(message);
        assertThat(i.action()).isEqualTo("search");
        assertThat(i.query()).isEqualTo("py");
    }
}
