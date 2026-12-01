package tech.wenisch.gofer.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.wenisch.gofer.config.GoferProperties;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class UrlSignerTest {

    private static UrlSigner signer(String key, Path dir) {
        GoferProperties props = new GoferProperties();
        props.setSigningKey(key);
        return new UrlSigner(props, dir.toString());
    }

    @Test
    void acceptsAnUntouchedLink(@TempDir Path dir) {
        UrlSigner s = signer("secret", dir);
        String sig = s.sign(7, 2_000, 3, "MCP", 11);
        assertThat(s.verify(7, 2_000, 3, "MCP", 11, sig, 1_000)).isTrue();
    }

    @Test
    void rejectsEveryTamperedField(@TempDir Path dir) {
        UrlSigner s = signer("secret", dir);
        String sig = s.sign(7, 2_000, 3, "MCP", 11);
        assertThat(s.verify(8, 2_000, 3, "MCP", 11, sig, 1_000)).as("artifact").isFalse();
        assertThat(s.verify(7, 2_001, 3, "MCP", 11, sig, 1_000)).as("expiry").isFalse();
        assertThat(s.verify(7, 2_000, 4, "MCP", 11, sig, 1_000)).as("agent").isFalse();
        assertThat(s.verify(7, 2_000, 3, "A2A", 11, sig, 1_000)).as("channel").isFalse();
        assertThat(s.verify(7, 2_000, 3, "MCP", 12, sig, 1_000)).as("request").isFalse();
        assertThat(s.verify(7, 2_000, 3, "MCP", 11, sig + "x", 1_000)).as("signature").isFalse();
        assertThat(s.verify(7, 2_000, 3, "MCP", 11, null, 1_000)).as("missing").isFalse();
    }

    @Test
    void rejectsExpiredLinks(@TempDir Path dir) {
        UrlSigner s = signer("secret", dir);
        String sig = s.sign(7, 2_000, 3, "MCP", 11);
        assertThat(s.verify(7, 2_000, 3, "MCP", 11, sig, 2_000)).as("on the second").isTrue();
        assertThat(s.verify(7, 2_000, 3, "MCP", 11, sig, 2_001)).as("one second late").isFalse();
    }

    @Test
    void aDifferentKeyDoesNotVerify(@TempDir Path dir) {
        String sig = signer("one", dir).sign(1, 100, 0, "DIRECT", 0);
        assertThat(signer("two", dir).verify(1, 100, 0, "DIRECT", 0, sig, 1)).isFalse();
    }

    @Test
    void generatesAndReusesAKeyFile(@TempDir Path dir) throws Exception {
        UrlSigner first = signer("", dir);
        assertThat(dir.resolve("signing.key")).exists();
        String sig = first.sign(1, 100, 0, "DIRECT", 0);

        UrlSigner afterRestart = signer("", dir);
        assertThat(afterRestart.verify(1, 100, 0, "DIRECT", 0, sig, 1)).as("links survive a restart").isTrue();

        Files.delete(dir.resolve("signing.key"));
        assertThat(signer("", dir).verify(1, 100, 0, "DIRECT", 0, sig, 1)).as("new key, old links dead").isFalse();
    }
}
