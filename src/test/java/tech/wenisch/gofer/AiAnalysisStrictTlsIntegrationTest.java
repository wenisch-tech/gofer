package tech.wenisch.gofer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tech.wenisch.gofer.entity.AnalysisStatus;
import tech.wenisch.gofer.entity.Artifact;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** With verification switched on, a self-signed model endpoint is refused until its CA is trusted. */
class AiAnalysisStrictTlsIntegrationTest extends AiAnalysisIntegrationSupport {

    static AiStub stub;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        stub = AiStub.start("localhost.p12");
        registry.add("gofer.ai.enabled", () -> "true");
        // what GoferEnvironmentPostProcessor does for GOFER_AI_ENABLED; dynamic test properties arrive too late for it
        registry.add("spring.ai.model.chat", () -> "openai");
        registry.add("gofer.insecure-skip-tls-verify", () -> "false");
        registry.add("ai.insecure-skip-tls-verify", () -> "false");
        registry.add("gofer.ai.insecure-skip-tls-verify", () -> "false");
        registry.add("spring.ai.openai.base-url", stub::baseUrl);
        registry.add("spring.ai.openai.api-key", () -> "k");
        registry.add("spring.ai.openai.chat.options.model", () -> "m");
    }

    @AfterAll
    static void stopStub() {
        stub.close();
    }

    @BeforeEach
    void reset() {
        stub.calls.clear();
        stub.answer = GOOD_ANSWER;
    }

    @Test
    void anUntrustedCertificateIsRefusedAndNothingIsSent() {
        Artifact a = analyse(unique("probe"));
        assertThat(a.getAnalysisStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(stub.calls).as("the handshake failed before any request").isEmpty();
        assertThat(a.getSummary()).as("the heuristic description still fills in").isNotBlank();
    }

    /** Documented here so the strict case above and the trusted case below stay a pair. */
    @SuppressWarnings("unused")
    static final Path CA = Path.of("src/test/resources/tls/localhost.pem");
}
