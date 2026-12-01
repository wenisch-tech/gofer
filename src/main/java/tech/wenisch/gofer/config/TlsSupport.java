package tech.wenisch.gofer.config;

import lombok.extern.slf4j.Slf4j;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Outbound TLS policy. Air-gapped sites usually run private CAs, so verification is off by default
 * (see {@code gofer.insecure-skip-tls-verify}); it can be switched on, optionally together with an
 * extra PEM bundle of trusted CAs.
 */
@Slf4j
public final class TlsSupport {

    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private TlsSupport() {
    }

    /** Logs the "verification is off" warning once per component. */
    public static void warnInsecure(String component) {
        if (WARNED.add(component)) {
            log.warn("TLS certificate verification is disabled for {}. Set GOFER_INSECURE_SKIP_TLS_VERIFY=false "
                    + "(optionally with GOFER_EXTRA_CA_CERTS) to turn it back on.", component);
        }
    }

    public static final HostnameVerifier TRUST_ALL_HOSTNAMES = (hostname, session) -> true;

    public static TrustManager[] trustAllManagers() {
        return new TrustManager[]{new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        }};
    }

    /**
     * Trust managers for verified TLS: the JVM defaults plus the certificates of {@code extraCaPath}
     * when it is set. Returns {@code null} (meaning "use the defaults") when there is nothing to add.
     */
    public static TrustManager[] verifiedManagers(String extraCaPath) {
        if (extraCaPath == null || extraCaPath.isBlank()) {
            return null;
        }
        try {
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);

            TrustManagerFactory defaults = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            defaults.init((KeyStore) null);
            int index = 0;
            for (TrustManager tm : defaults.getTrustManagers()) {
                if (tm instanceof X509TrustManager x509) {
                    for (X509Certificate cert : x509.getAcceptedIssuers()) {
                        store.setCertificateEntry("default-" + index++, cert);
                    }
                }
            }

            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            try (InputStream in = Files.newInputStream(Path.of(extraCaPath.trim()))) {
                Collection<? extends Certificate> extra = factory.generateCertificates(in);
                for (Certificate cert : extra) {
                    store.setCertificateEntry("extra-" + index++, cert);
                }
                log.info("Loaded {} extra CA certificate(s) from {}", extra.size(), extraCaPath);
            }

            TrustManagerFactory merged = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            merged.init(store);
            return merged.getTrustManagers();
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException("Cannot load GOFER_EXTRA_CA_CERTS from " + extraCaPath, e);
        }
    }

    /** An {@link SSLContext} following the policy: trust-all, extra-CA, or the JVM default. */
    public static SSLContext sslContext(boolean insecure, String extraCaPath) {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            TrustManager[] managers = insecure ? trustAllManagers() : verifiedManagers(extraCaPath);
            context.init(null, managers, new SecureRandom());
            return context;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot build the TLS context", e);
        }
    }
}
