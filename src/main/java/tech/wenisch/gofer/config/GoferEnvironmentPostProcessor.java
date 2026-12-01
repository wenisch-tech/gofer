package tech.wenisch.gofer.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns the plain on/off switches operators set ({@code GOFER_AI_ENABLED},
 * {@code GOFER_METRICS_PROMETHEUS_ENABLED}) into the framework properties they stand for. Spring AI
 * refuses to start an OpenAI model without an API key, and the Prometheus endpoint takes an access
 * level rather than a boolean, so neither can be driven from a yaml placeholder alone.
 */
public class GoferEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> overrides = new LinkedHashMap<>();

        if (environment.getProperty("gofer.ai.enabled", Boolean.class, false)) {
            overrides.put("spring.ai.model.chat", "openai");
            // Local OpenAI-compatible servers (Ollama, vLLM, LiteLLM) often need no key, but the client wants one.
            // Docker Compose and similar tools pass unset variables as empty strings, which count as "set".
            if (isBlank(environment.getProperty("spring.ai.openai.api-key"))) {
                overrides.put("spring.ai.openai.api-key", "none");
            }
            if (isBlank(environment.getProperty("spring.ai.openai.base-url"))) {
                overrides.put("spring.ai.openai.base-url", "https://api.openai.com/v1");
            }
        }
        if (environment.getProperty("gofer.metrics.prometheus.enabled", Boolean.class, false)) {
            overrides.put("management.endpoint.prometheus.access", "unrestricted");
        }

        if (!overrides.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource("goferSwitches", overrides));
        }

    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Override
    public int getOrder() {
        // After ConfigDataEnvironmentPostProcessor, so application.yml and the environment are loaded.
        return Ordered.LOWEST_PRECEDENCE;
    }
}
