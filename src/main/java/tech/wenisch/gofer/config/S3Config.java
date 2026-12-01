package tech.wenisch.gofer.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.SdkHttpConfigurationOption;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.utils.AttributeMap;

import java.net.URI;

/** The single S3 client Gofer uses; the bucket and prefix are configured, not chosen per request. */
@Slf4j
@Configuration
public class S3Config {

    @Bean(destroyMethod = "close")
    public S3Client s3Client(S3Properties s3, GoferProperties gofer) {
        AwsCredentialsProvider credentials = s3.getAccessKey() == null || s3.getAccessKey().isBlank()
                ? DefaultCredentialsProvider.builder().build()
                : StaticCredentialsProvider.create(AwsBasicCredentials.create(s3.getAccessKey(), s3.getSecretKey()));

        var builder = S3Client.builder()
                .credentialsProvider(credentials)
                .region(Region.of(s3.getRegion()))
                .httpClient(httpClient(s3.isInsecureSkipTlsVerify(), gofer.getExtraCaCerts()))
                // MinIO, Ceph and RustFS do not support the newer default checksum behaviour.
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build());

        if (s3.getEndpointUrl() != null && !s3.getEndpointUrl().isBlank()) {
            builder.endpointOverride(URI.create(s3.getEndpointUrl()));
        }
        return builder.build();
    }

    static SdkHttpClient httpClient(boolean insecure, String extraCaCerts) {
        UrlConnectionHttpClient.Builder http = UrlConnectionHttpClient.builder();
        if (insecure) {
            TlsSupport.warnInsecure("S3");
            // TRUST_ALL_CERTIFICATES also disables hostname verification, which matters for
            // self-signed certificates issued for another name or an IP address.
            return http.buildWithDefaults(AttributeMap.builder()
                    .put(SdkHttpConfigurationOption.TRUST_ALL_CERTIFICATES, true)
                    .build());
        }
        var managers = TlsSupport.verifiedManagers(extraCaCerts);
        if (managers != null) {
            http.tlsTrustManagersProvider(() -> managers);
        }
        return http.build();
    }
}
