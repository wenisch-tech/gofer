package tech.wenisch.gofer.config;

import org.springframework.ai.openai.http.okhttp.OpenAiHttpClientBuilderCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.net.ssl.SSLContext;
import javax.net.ssl.X509TrustManager;

/**
 * Applies the outbound TLS policy to the OpenAI-compatible endpoint. The OpenAI client is built on
 * OkHttp, which does not use the JDK defaults or Spring's RestClient settings.
 */
@Configuration
@ConditionalOnProperty(name = "gofer.ai.enabled", havingValue = "true")
public class AiTlsConfig {

    @Bean
    public OpenAiHttpClientBuilderCustomizer goferOpenAiTlsCustomizer(GoferProperties props) {
        boolean insecure = props.getAi().isInsecureSkipTlsVerify();
        String extraCa = props.getExtraCaCerts();
        return builder -> {
            if (insecure) {
                TlsSupport.warnInsecure("the AI endpoint");
                SSLContext context = TlsSupport.sslContext(true, null);
                builder.sslSocketFactory(context.getSocketFactory())
                        .trustManager((X509TrustManager) TlsSupport.trustAllManagers()[0])
                        .hostnameVerifier(TlsSupport.TRUST_ALL_HOSTNAMES);
            } else if (extraCa != null && !extraCa.isBlank()) {
                var managers = TlsSupport.verifiedManagers(extraCa);
                SSLContext context = TlsSupport.sslContext(false, extraCa);
                builder.sslSocketFactory(context.getSocketFactory())
                        .trustManager((X509TrustManager) managers[0]);
            }
        };
    }
}
