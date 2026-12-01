package tech.wenisch.gofer.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import tech.wenisch.gofer.TestData;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactStatus;
import tech.wenisch.gofer.repository.ArtifactRepository;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class CatalogServiceTest {

    @Mock
    ArtifactRepository repository;
    @Mock
    ApplicationEventPublisher events;

    CatalogService catalog;
    final List<Artifact> stored = new ArrayList<>();

    @BeforeEach
    void setUp() {
        lenient().when(repository.findAllByStatus(ArtifactStatus.APPROVED))
                .thenAnswer(i -> stored.stream().filter(a -> a.getStatus() == ArtifactStatus.APPROVED).toList());
        catalog = new CatalogService(repository, events);
    }

    @Test
    void resolvesByNameAliasAndDisplayName() {
        Artifact maven = TestData.artifact("maven", "3.9.6", "any", "any", "mvn", "apache-maven");
        maven.setDisplayName("Apache Maven");
        stored.add(maven);

        for (String ask : List.of("maven", "MVN", "Apache Maven", "apache_maven")) {
            assertThat(catalog.resolve(ask, null, null, null).best()).as(ask).isSameAs(maven);
        }
        assertThat(catalog.resolve("gradle", null, null, null).best()).isNull();
        assertThat(catalog.resolve("", null, null, null).best()).isNull();
    }

    @Test
    void prefersTheExactPlatformThenPlatformIndependent() {
        Artifact any = TestData.artifact("tool", "1.0", "any", "any");
        Artifact linux = TestData.artifact("tool", "1.0", "linux", "amd64");
        Artifact arm = TestData.artifact("tool", "1.0", "linux", "arm64");
        Artifact mac = TestData.artifact("tool", "1.0", "darwin", "arm64");
        stored.addAll(List.of(any, mac, arm, linux));

        assertThat(catalog.resolve("tool", null, null, null).best()).as("default linux/amd64").isSameAs(linux);
        assertThat(catalog.resolve("tool", null, "linux", "arm64").best()).isSameAs(arm);
        assertThat(catalog.resolve("tool", null, "darwin", "arm64").best()).isSameAs(mac);
        assertThat(catalog.resolve("tool", null, "windows", "amd64").best()).as("falls back to 'any'").isSameAs(any);
    }

    @Test
    void doesNotHandOutAnotherPlatformsBinary() {
        stored.add(TestData.artifact("tool", "1.0", "darwin", "arm64"));
        assertThat(catalog.resolve("tool", null, "linux", "amd64").best()).isNull();
    }

    @Test
    void picksTheNewestMatchingVersion() {
        Artifact v17 = TestData.artifact("java", "17.0.9", "linux", "amd64");
        Artifact v21 = TestData.artifact("java", "21.0.3", "linux", "amd64");
        Artifact v21b = TestData.artifact("java", "21.0.10", "linux", "amd64");
        stored.addAll(List.of(v17, v21, v21b));

        assertThat(catalog.resolve("java", null, null, null).best()).as("newest").isSameAs(v21b);
        assertThat(catalog.resolve("java", "17", null, null).best()).isSameAs(v17);
        assertThat(catalog.resolve("java", "21.0.3", null, null).best()).isSameAs(v21);
        assertThat(catalog.resolve("java", ">=18", null, null).best()).isSameAs(v21b);
        assertThat(catalog.resolve("java", "11", null, null).best()).isNull();
    }

    @Test
    void neverOffersUnapprovedOrMissingBinaries() {
        Artifact discovered = TestData.discovered("jq", "1.7");
        Artifact revoked = TestData.artifact("yq", "4", "linux", "amd64");
        revoked.setStatus(ArtifactStatus.REVOKED);
        Artifact missing = TestData.artifact("git", "2.43", "linux", "amd64");
        missing.setMissingFromBucket(true);
        stored.addAll(List.of(discovered, revoked, missing));

        assertThat(catalog.resolve("jq", null, null, null).best()).isNull();
        assertThat(catalog.resolve("yq", null, null, null).best()).isNull();
        assertThat(catalog.resolve("git", null, null, null).best()).isNull();
        assertThat(catalog.search("")).isEmpty();
    }

    @Test
    void searchRanksExactBeforePrefixBeforeSubstring() {
        Artifact exact = TestData.artifact("java", "21", "linux", "amd64");
        Artifact prefix = TestData.artifact("javascript-runtime", "1", "linux", "amd64");
        Artifact contains = TestData.artifact("openjdk-java-tools", "1", "linux", "amd64");
        Artifact byDescription = TestData.artifact("zulu", "1", "linux", "amd64");
        byDescription.setSummary("A build of the Java platform");
        stored.addAll(List.of(contains, byDescription, prefix, exact));

        assertThat(catalog.search("java")).extracting(Artifact::getToolName)
                .containsExactly("java", "javascript-runtime", "openjdk-java-tools", "zulu");
    }

    @Test
    void editingLocksTheDescriptionAndCleansInput() {
        Artifact a = TestData.artifact("maven", "3.9.6", "any", "any");
        org.mockito.Mockito.when(repository.findById(a.getId())).thenReturn(java.util.Optional.of(a));
        org.mockito.Mockito.when(repository.save(a)).thenReturn(a);

        catalog.update(a.getId(), new CatalogService.MetadataUpdate("Apache Maven", null, null, "Linux", "x86_64",
                List.of("mvn", " ", "mvn", "apache-maven"), "Builds Java\u0000 projects", null, null, null));

        assertThat(a.getToolName()).isEqualTo("apache-maven");
        assertThat(a.getOs()).isEqualTo("linux");
        assertThat(a.getArch()).isEqualTo("amd64");
        assertThat(a.getAliases()).containsExactly("mvn", "apache-maven");
        assertThat(a.getSummary()).doesNotContain("\u0000");
        assertThat(a.isDescriptionLockedByAdmin()).isTrue();
    }
}
