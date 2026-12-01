package tech.wenisch.gofer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactKind;
import tech.wenisch.gofer.entity.ArtifactStatus;
import tech.wenisch.gofer.entity.RequestStatus;
import tech.wenisch.gofer.repository.ArtifactRepository;
import tech.wenisch.gofer.repository.BinaryRequestRepository;
import tech.wenisch.gofer.service.RequestService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What happens when an admin uploads through the UI, with the bucket mocked. */
class AdminUploadIntegrationTest extends IntegrationTestSupport {

    @Autowired
    MockMvc mvc;
    @Autowired
    ArtifactRepository artifactRepository;
    @Autowired
    BinaryRequestRepository requestRepository;
    @Autowired
    RequestService requests;

    @BeforeEach
    void storeUploadsInTheMockBucket() throws Exception {
        doAnswer(invocation -> {
            bucket.put(invocation.getArgument(0), Files.readAllBytes(invocation.<Path>getArgument(1)));
            return "etag-123";
        }).when(storage).upload(anyString(), org.mockito.ArgumentMatchers.any(Path.class), anyLong(), anyString());
        org.mockito.Mockito.when(storage.keyFor(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenAnswer(i -> "binaries/" + i.getArgument(0) + "/" + i.getArgument(1) + "/" + i.getArgument(2)
                        + "-" + i.getArgument(3) + "/" + i.getArgument(4));
    }

    private static byte[] elf() {
        byte[] b = new byte[512];
        b[0] = 0x7F; b[1] = 'E'; b[2] = 'L'; b[3] = 'F'; b[4] = 2; b[5] = 1; b[18] = (byte) 0xB7;
        return b;
    }

    private Artifact await(Long id, java.util.function.Predicate<Artifact> done) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        Artifact a = artifactRepository.findById(id).orElseThrow();
        while (!done.test(a) && Instant.now().isBefore(deadline)) {
            Thread.sleep(100);
            a = artifactRepository.findById(id).orElseThrow();
        }
        return a;
    }

    @Test
    void uploadingStoresTheFileDescribesItAndMakesItAvailable() throws Exception {
        String tool = unique("probe");
        byte[] content = elf();
        String name = tool + "-2.5.0-linux-arm64";

        String json = mvc.perform(multipart("/api/admin/artifacts")
                        .file(new MockMultipartFile("file", name, "application/octet-stream", content))
                        .param("approve", "true")
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.toolName").value(tool))
                .andExpect(jsonPath("$.version").value("2.5.0"))
                .andExpect(jsonPath("$.os").value("linux"))
                .andExpect(jsonPath("$.arch").value("arm64"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.sha256").value(sha256(content)))
                .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(json.replaceAll(".*\"id\":(\\d+).*", "$1"));

        assertThat(bucket).containsKey("binaries/" + tool + "/2.5.0/linux-arm64/" + name);
        assertThat(catalog.resolve(tool, null, "linux", "arm64").best()).isNotNull();

        // hashing, inspection and description run in the background
        Artifact analysed = await(id, a -> a.getKind() != ArtifactKind.UNKNOWN && a.getSummary() != null);
        assertThat(analysed.getKind()).isEqualTo(ArtifactKind.ELF);
        assertThat(analysed.getArch()).as("magic bytes win").isEqualTo("arm64");
        assertThat(analysed.getSummary()).contains("2.5.0");
        assertThat(analysed.getUsage()).contains("chmod +x");
    }

    @Test
    void uploadingForARequestAnswersItAndCreditsTheAdmin() throws Exception {
        String tool = unique("lens");
        var agent = agents.create(unique("agent"), null).agent();
        long requestId = requests.request(agent, new RequestService.Ask(tool, null, null, null, "to see")).request().getId();

        mvc.perform(multipart("/api/admin/artifacts")
                        .file(new MockMultipartFile("file", tool + "-1-linux-amd64", "application/octet-stream", elf()))
                        .param("fulfill", String.valueOf(requestId))
                        .with(user("alice@example.test").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk());

        assertThat(requestRepository.findById(requestId)).get().satisfies(r -> {
            assertThat(r.getStatus()).isEqualTo(RequestStatus.FULFILLED);
            assertThat(r.getResolvedBy()).isEqualTo("alice@example.test");
            assertThat(r.getArtifact().getToolName()).isEqualTo(tool);
        });
    }

    @Test
    void anUploadCanWaitForApproval() throws Exception {
        String tool = unique("draft");
        mvc.perform(multipart("/api/admin/artifacts")
                        .file(new MockMultipartFile("file", tool + "-1-linux-amd64", "application/octet-stream", elf()))
                        .param("approve", "false")
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISCOVERED"));
        assertThat(catalog.resolve(tool, null, null, null).best()).as("not offered before approval").isNull();
    }

    @Test
    void anExplicitToolNameAndPlatformOverrideTheFileName() throws Exception {
        String tool = unique("custom");
        mvc.perform(multipart("/api/admin/artifacts")
                        .file(new MockMultipartFile("file", "download.bin", "application/octet-stream", elf()))
                        .param("toolName", tool.toUpperCase()).param("version", "9").param("os", "Linux").param("arch", "x86_64")
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.toolName").value(tool))
                .andExpect(jsonPath("$.version").value("9"))
                .andExpect(jsonPath("$.arch").value("amd64"));
    }

    @Test
    void anEmptyUploadIsRefusedWithAReadableMessage() throws Exception {
        mvc.perform(multipart("/api/admin/artifacts")
                        .file(new MockMultipartFile("file", "empty", "application/octet-stream", new byte[0]))
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Choose a file to upload"));
    }

    @Test
    void uploadingRequiresAnAdmin() throws Exception {
        mvc.perform(multipart("/api/admin/artifacts")
                        .file(new MockMultipartFile("file", "x", "application/octet-stream", elf()))
                        .with(user("bob").roles("USER")).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void deletingRemovesTheObjectAndTheCatalogEntry() throws Exception {
        String tool = unique("scrap");
        Artifact a = publish(tool, "1", "x".getBytes());

        mvc.perform(delete("/api/admin/artifacts/" + a.getId()).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk());

        verify(storage).delete(eq(a.getS3Key()));
        assertThat(artifactRepository.findById(a.getId())).isEmpty();
        assertThat(catalog.resolve(tool, null, null, null).best()).isNull();
    }

    @Test
    void approvingAndWithdrawingChangeWhatAgentsCanGet() throws Exception {
        String tool = unique("gauge");
        Artifact a = TestData.discovered(tool, "1");
        a.setId(null);
        a.setS3Key("binaries/" + tool + "/1/x");
        a = catalog.save(a);
        assertThat(a.getStatus()).isEqualTo(ArtifactStatus.DISCOVERED);

        mvc.perform(post("/api/admin/artifacts/" + a.getId() + "/approve").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        assertThat(catalog.resolve(tool, null, null, null).best()).isNotNull();

        mvc.perform(post("/api/admin/artifacts/" + a.getId() + "/revoke").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVOKED"));
        assertThat(catalog.resolve(tool, null, null, null).best()).isNull();
    }
}
