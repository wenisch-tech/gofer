package tech.wenisch.gofer.config;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.http.HttpExecuteRequest;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.SdkHttpFullRequest;
import software.amazon.awssdk.http.SdkHttpMethod;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Path;
import java.security.KeyStore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Outbound TLS against real self-signed endpoints: lenient by default (air-gapped sites run private
 * CAs), strict on request, and strict plus a trusted extra CA bundle.
 */
class OutboundTlsTest {

    private static final String LOCALHOST_CA = Path.of("src/test/resources/tls/localhost.pem").toAbsolutePath().toString();

    private HttpsServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private int serve(String keystore) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = getClass().getResourceAsStream("/tls/" + keystore)) {
            store.load(in, "changeit".toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, "changeit".toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);

        server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context));
        server.createContext("/", exchange -> {
            byte[] body = "ok".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server.getAddress().getPort();
    }

    private static int get(SdkHttpClient client, int port) throws IOException {
        SdkHttpFullRequest request = SdkHttpFullRequest.builder()
                .uri(URI.create("https://localhost:" + port + "/")).method(SdkHttpMethod.GET).build();
        return client.prepareRequest(HttpExecuteRequest.builder().request(request).build())
                .call().httpResponse().statusCode();
    }

    @Test
    void s3AcceptsASelfSignedCertificateByDefault() throws Exception {
        int port = serve("localhost.p12");
        assertThat(get(S3Config.httpClient(true, null), port)).isEqualTo(200);
    }

    @Test
    void s3AcceptsACertificateIssuedForAnotherHostByDefault() throws Exception {
        int port = serve("wrong-host.p12");
        assertThat(get(S3Config.httpClient(true, null), port)).isEqualTo(200);
    }

    @Test
    void s3RefusesAnUntrustedCertificateWhenVerificationIsOn() throws Exception {
        int port = serve("localhost.p12");
        assertThatThrownBy(() -> get(S3Config.httpClient(false, null), port)).isInstanceOf(IOException.class);
    }

    @Test
    void s3TrustsTheExtraCaBundleWhenVerificationIsOn() throws Exception {
        int port = serve("localhost.p12");
        assertThat(get(S3Config.httpClient(false, LOCALHOST_CA), port)).isEqualTo(200);
    }

    @Test
    void anExtraCaDoesNotVouchForAnotherServer() throws Exception {
        int port = serve("wrong-host.p12");
        assertThatThrownBy(() -> get(S3Config.httpClient(false, LOCALHOST_CA), port)).isInstanceOf(IOException.class);
    }

    @Test
    void theSslContextHelperFollowsThePolicy() throws Exception {
        int port = serve("localhost.p12");
        for (boolean insecure : new boolean[]{true}) {
            SSLContext context = TlsSupport.sslContext(insecure, null);
            try (var socket = context.getSocketFactory().createSocket("localhost", port)) {
                ((javax.net.ssl.SSLSocket) socket).startHandshake();
            }
        }
        SSLContext strict = TlsSupport.sslContext(false, null);
        assertThatThrownBy(() -> {
            try (var socket = strict.getSocketFactory().createSocket("localhost", port)) {
                ((javax.net.ssl.SSLSocket) socket).startHandshake();
            }
        }).isInstanceOf(javax.net.ssl.SSLHandshakeException.class);
        SSLContext withCa = TlsSupport.sslContext(false, LOCALHOST_CA);
        try (var socket = withCa.getSocketFactory().createSocket("localhost", port)) {
            ((javax.net.ssl.SSLSocket) socket).startHandshake();
        }
    }

    @Test
    void aMissingCaFileIsAClearStartupError() {
        assertThatThrownBy(() -> TlsSupport.verifiedManagers("/does/not/exist.pem"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("GOFER_EXTRA_CA_CERTS");
    }
}
