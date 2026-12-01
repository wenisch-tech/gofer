package tech.wenisch.gofer;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.service.AgentService;
import tech.wenisch.gofer.service.CatalogService;
import tech.wenisch.gofer.service.S3Storage;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * One application context for all integration tests: in-memory H2, a mocked bucket and quiet
 * schedulers. Tests create their own agents and tools under unique names so they do not interfere.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:gofer-it;DB_CLOSE_DELAY=-1",
        "app.data-dir=target/it-data",
        "gofer.signing-key=integration-test-key",
        "gofer.catalog.scan-initial-delay=1h",
        "gofer.catalog.scan-interval=1h",
        "s3.endpoint-url=http://localhost:1",
        "authentication.disabled=false",
        "spring.lifecycle.timeout-per-shutdown-phase=1s",
})
@AutoConfigureMockMvc
public abstract class IntegrationTestSupport {

    @LocalServerPort
    protected int port;

    @MockitoBean
    protected S3Storage storage;

    @Autowired
    protected AgentService agents;
    @Autowired
    protected CatalogService catalog;

    /** Bytes the mocked bucket returns, by S3 key. */
    protected final Map<String, byte[]> bucket = new HashMap<>();

    @BeforeEach
    void mockBucket() {
        bucket.clear();
        when(storage.ensureBucket()).thenReturn(true);
        when(storage.isReachable()).thenReturn(true);
        when(storage.bucket()).thenReturn("test");
        when(storage.prefix()).thenReturn("binaries");
        when(storage.open(anyString())).thenAnswer(invocation -> {
            byte[] bytes = bucket.get(invocation.<String>getArgument(0));
            if (bytes == null) {
                throw new IllegalStateException("no such key");
            }
            return new ResponseInputStream<>(GetObjectResponse.builder().contentLength((long) bytes.length).build(),
                    AbortableInputStream.create(new ByteArrayInputStream(bytes)));
        });
    }

    protected String base() {
        return "http://localhost:" + port;
    }

    protected static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** An approved artifact whose content sits in the mocked bucket. */
    protected Artifact publish(String tool, String version, byte[] content, String... aliases) {
        Artifact a = TestData.artifact(tool, version, "linux", "amd64", aliases);
        a.setId(null);
        a.setFileName(tool + "-" + version);
        a.setS3Key("binaries/" + tool + "/" + version + "/linux-amd64/" + a.getFileName());
        a.setSizeBytes(content.length);
        a.setSha256(sha256(content));
        bucket.put(a.getS3Key(), content);
        return catalog.save(a);
    }

    protected static String sha256(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
