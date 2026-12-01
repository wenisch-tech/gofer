package tech.wenisch.gofer.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GoferEnvironmentPostProcessorTest {

    private final GoferEnvironmentPostProcessor processor = new GoferEnvironmentPostProcessor();

    private MockEnvironment environment() {
        MockEnvironment env = new MockEnvironment();
        // what application.yml sets
        env.getPropertySources().addLast(new MapPropertySource("yaml", Map.of(
                "spring.ai.model.chat", "none", "management.endpoint.prometheus.access", "none")));
        return env;
    }

    @Test
    void leavesEverythingOffByDefault() {
        MockEnvironment env = environment();
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty("spring.ai.model.chat")).isEqualTo("none");
        assertThat(env.getProperty("management.endpoint.prometheus.access")).isEqualTo("none");
        assertThat(env.getProperty("spring.ai.openai.api-key")).isNull();
    }

    @Test
    void enablesTheChatModelAndSuppliesAPlaceholderKey() {
        MockEnvironment env = environment().withProperty("gofer.ai.enabled", "true");
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty("spring.ai.model.chat")).isEqualTo("openai");
        assertThat(env.getProperty("spring.ai.openai.api-key")).isEqualTo("none");
    }

    @Test
    void anOperatorsOwnApiKeyWins() {
        MockEnvironment env = environment().withProperty("gofer.ai.enabled", "true")
                .withProperty("spring.ai.openai.api-key", "sk-real");
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty("spring.ai.openai.api-key")).isEqualTo("sk-real");
    }

    @Test
    void emptyValuesFromComposeCountAsUnset() {
        MockEnvironment env = environment().withProperty("gofer.ai.enabled", "true")
                .withProperty("spring.ai.openai.api-key", "").withProperty("spring.ai.openai.base-url", " ");
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty("spring.ai.openai.api-key")).isEqualTo("none");
        assertThat(env.getProperty("spring.ai.openai.base-url")).isEqualTo("https://api.openai.com/v1");
    }

    @Test
    void aConfiguredBaseUrlIsKept() {
        MockEnvironment env = environment().withProperty("gofer.ai.enabled", "true")
                .withProperty("spring.ai.openai.base-url", "http://vllm.internal:8000/v1");
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty("spring.ai.openai.base-url")).isEqualTo("http://vllm.internal:8000/v1");
    }

    @Test
    void opensThePrometheusEndpointOnRequest() {
        MockEnvironment env = environment().withProperty("gofer.metrics.prometheus.enabled", "true");
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty("management.endpoint.prometheus.access")).isEqualTo("unrestricted");
    }

    @Test
    void falseMeansOff() {
        MockEnvironment env = environment().withProperty("gofer.ai.enabled", "false");
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty("spring.ai.model.chat")).isEqualTo("none");
    }
}
