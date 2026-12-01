package tech.wenisch.gofer.mcp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tech.wenisch.gofer.TestData;
import tech.wenisch.gofer.entity.Artifact;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GoferToolFactoryTest {

    private final GoferToolFactory factory = new GoferToolFactory(null, null);

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "jq | get_jq",
            "apache-maven | get_apache-maven",
            "python-3.12 | get_python-3_12",
            "c++ | get_c",
            "node.js | get_node_js",
    })
    void derivesToolNamesFromCatalogNames(String tool, String expected) {
        assertThat(GoferToolFactory.toolId(tool)).isEqualTo(expected);
    }

    @Test
    void namesAreValidForStrictClients() {
        for (String tool : List.of("a", "jq", "apache-maven", "x".repeat(200), "node.js", "c++", "weird name!")) {
            String id = GoferToolFactory.toolId(tool);
            assertThat(id).matches("^[a-zA-Z0-9_-]{1,64}$");
        }
    }

    @Test
    void aCatalogEntryCannotShadowAFixedTool() {
        assertThat(GoferToolFactory.toolId("binary")).as("would be get_binary").isNull();
        assertThat(GoferToolFactory.toolId("---")).isNull();
    }

    @Test
    void describesAToolFromItsCatalogEntries() {
        Artifact linux = TestData.artifact("maven", "3.9.6", "linux", "amd64", "mvn");
        linux.setDisplayName("Apache Maven");
        linux.setSummary("Builds and manages Java projects.");
        linux.setRequires(List.of("java>=17"));
        Artifact old = TestData.artifact("maven", "3.8.8", "linux", "amd64");

        var spec = factory.dynamicTool("maven", List.of(linux, old));

        assertThat(spec.tool().name()).isEqualTo("get_maven");
        assertThat(spec.tool().description()).contains("Apache Maven", "Builds and manages Java projects.",
                "3.9.6", "3.8.8", "linux/amd64", "java>=17");
        assertThat(spec.tool().description().length()).isLessThanOrEqualTo(1500);
    }

    @Test
    void keepsLongDescriptionsWithinTheLimit() {
        Artifact a = TestData.artifact("tool", "1", "linux", "amd64");
        a.setSummary("s".repeat(5000));
        assertThat(factory.dynamicTool("tool", List.of(a)).tool().description()).hasSizeLessThanOrEqualTo(1500);
    }

    @Test
    void offersOnlyThePlatformsThatExist() {
        Artifact linux = TestData.artifact("tool", "1", "linux", "amd64");
        Artifact mac = TestData.artifact("tool", "1", "darwin", "arm64");
        var schema = factory.dynamicTool("tool", List.of(linux, mac)).tool().inputSchema();
        assertThat(schema.toString()).contains("linux").contains("darwin").contains("arm64");
    }

    @Test
    void definesTheFourFixedTools() {
        assertThat(factory.coreTools()).extracting(s -> s.tool().name())
                .containsExactly("search_binaries", "request_binary", "check_request", "get_binary");
    }
}
