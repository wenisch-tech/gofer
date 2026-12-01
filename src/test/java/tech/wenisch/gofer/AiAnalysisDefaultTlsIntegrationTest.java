package tech.wenisch.gofer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tech.wenisch.gofer.entity.AnalysisStatus;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.service.AiAnalysisService;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The default setup of an air-gapped site: an OpenAI-compatible server behind a self-signed certificate
 * that is not even issued for the host name it is reached under. It has to just work.
 */
class AiAnalysisDefaultTlsIntegrationTest extends AiAnalysisIntegrationSupport {

    static AiStub stub;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        stub = AiStub.start("wrong-host.p12");
        registry.add("gofer.ai.enabled", () -> "true");
        // what GoferEnvironmentPostProcessor does for GOFER_AI_ENABLED; dynamic test properties arrive too late for it
        registry.add("spring.ai.model.chat", () -> "openai");
        registry.add("spring.ai.openai.base-url", stub::baseUrl);
        registry.add("spring.ai.openai.api-key", () -> "test-key");
        registry.add("spring.ai.openai.chat.options.model", () -> "test-model");
    }

    @AfterAll
    static void stopStub() {
        stub.close();
    }

    @Autowired
    AiAnalysisService ai;

    @BeforeEach
    void reset() {
        stub.calls.clear();
        stub.answer = GOOD_ANSWER;
    }

    @Test
    void theModelIsReportedAsAvailable() {
        assertThat(ai.isAvailable()).isTrue();
    }

    @Test
    void theModelDescribesTheBinaryAndTheAnswerIsCleanedBeforeItIsStored() {
        Artifact a = analyse(unique("probe"));

        assertThat(a.getAnalysisStatus()).isEqualTo(AnalysisStatus.DONE);
        assertThat(a.getAnalysisError()).isNull();
        assertThat(a.getDisplayName()).isEqualTo("Probe Pro");
        assertThat(a.getSummary()).isEqualTo("Measures things precisely.");
        assertThat(a.getCapabilities()).containsExactly("Measure", "Report");
        assertThat(a.getAliases()).as("normalised like tool names").containsExactly("probe", "pp");
        assertThat(a.getUsage()).contains("chmod +x");
        assertThat(a.getRequires()).containsExactly("glibc>=2.31");
    }

    @Test
    void theRequestCarriesTheKeyTheModelAndOnlyFactsAboutTheFile() {
        String tool = unique("probe");
        analyse(tool);

        assertThat(stub.calls).hasSize(1);
        AiStub.Call call = stub.calls.get(0);
        assertThat(call.authorization()).isEqualTo("Bearer test-key");
        assertThat(call.body().path("model").asString()).isEqualTo("test-model");
        String prompt = call.body().path("messages").toString();
        assertThat(prompt).contains(tool + "-1.0").contains("SCRIPT").contains("untrusted");
        assertThat(prompt).as("no secrets, no URLs of Gofer").doesNotContain("test-key").doesNotContain("localhost");
    }

    @Test
    void aHandEditedDescriptionIsNotOverwritten() {
        Artifact a = publish(unique("probe"), "1.0", "#!/bin/sh\n".getBytes());
        catalog.update(a.getId(), new tech.wenisch.gofer.service.CatalogService.MetadataUpdate(null, null, null, null,
                null, null, "Mine, edited by an admin.", null, null, null));

        analysis.analyze(a.getId());

        Artifact after = catalog.find(a.getId()).orElseThrow();
        assertThat(after.getSummary()).isEqualTo("Mine, edited by an admin.");
        assertThat(after.getAnalysisStatus()).isEqualTo(AnalysisStatus.DONE);
        assertThat(after.getSha256()).as("facts are still refreshed").isNotBlank();
    }

    @Test
    void garbageFromTheModelFailsTheAnalysisButKeepsAUsableDescription() {
        stub.answer = "Sorry, I cannot help with that.";
        Artifact a = analyse(unique("probe"));

        assertThat(a.getAnalysisStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(a.getAnalysisError()).isNotBlank();
        assertThat(a.getSummary()).as("the heuristic description fills in").contains("1.0");
    }

    @Test
    void aFailedRunDoesNotReplaceAnEarlierGoodDescription() {
        Artifact a = analyse(unique("probe"));
        assertThat(a.getSummary()).isEqualTo("Measures things precisely.");

        stub.answer = "not json";
        analysis.analyze(a.getId());

        Artifact after = catalog.find(a.getId()).orElseThrow();
        assertThat(after.getAnalysisStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(after.getSummary()).isEqualTo("Measures things precisely.");
    }

    @Test
    void oversizedOrHostileAnswersAreTrimmed() {
        stub.answer = "{\"displayName\":\"" + "N".repeat(900) + "\",\"summary\":\"ok\\u0000\\u001b[31m red\","
                + "\"capabilities\":[" + "\"c\",".repeat(60) + "\"c\"],\"aliases\":[\"../etc\",\" \"],"
                + "\"usage\":\"u\",\"requires\":[]}";
        Artifact a = analyse(unique("probe"));

        assertThat(a.getDisplayName()).hasSizeLessThanOrEqualTo(200);
        assertThat(a.getSummary()).doesNotContain("\u0000").doesNotContain("\u001b");
        assertThat(a.getCapabilities().size()).isLessThanOrEqualTo(12);
        assertThat(a.getAliases()).doesNotContain(" ").allSatisfy(alias -> assertThat(alias).doesNotContain("/"));
    }
}
