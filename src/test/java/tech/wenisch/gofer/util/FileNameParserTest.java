package tech.wenisch.gofer.util;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class FileNameParserTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "apache-maven-3.9.6-bin.tar.gz | apache-maven | 3.9.6 | any | any",
            "jq-1.7.1-linux-amd64 | jq | 1.7.1 | linux | amd64",
            "ripgrep-14.1.0-x86_64-linux | ripgrep | 14.1.0 | linux | amd64",
            "node-v22.22.0-linux-x64.tar.xz | node | 22.22.0 | linux | amd64",
            "OpenJDK21U-jdk_aarch64_linux_hotspot_21.0.3_9.tar.gz | openjdk21u-hotspot | 21.0.3 | linux | arm64",
            "kubectl | kubectl | - | any | any",
            "gh_2.45.0_macOS_arm64.zip | gh | 2.45.0 | darwin | arm64",
            "tool-1.0.0-rc1-linux-amd64 | tool | 1.0.0-rc1 | linux | amd64",
            "python-3.12.tgz | python | 3.12 | any | any",
    })
    void guessesNameVersionAndPlatform(String file, String tool, String version, String os, String arch) {
        FileNameParser.Guess g = FileNameParser.parse(file);
        assertThat(g.toolName()).isEqualTo(tool);
        assertThat(g.version()).isEqualTo(version == null ? "" : version);
        assertThat(g.os()).isEqualTo(os);
        assertThat(g.arch()).isEqualTo(arch);
    }
}
