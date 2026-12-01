package tech.wenisch.gofer;

import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactKind;
import tech.wenisch.gofer.entity.ArtifactStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Small builders so tests read as "what" rather than "how". */
public final class TestData {

    private static final AtomicLong IDS = new AtomicLong(1);

    private TestData() {
    }

    public static Artifact artifact(String tool, String version, String os, String arch, String... aliases) {
        Artifact a = new Artifact();
        a.setId(IDS.getAndIncrement());
        a.setToolName(tool);
        a.setVersion(version);
        a.setOs(os);
        a.setArch(arch);
        a.setAliases(new ArrayList<>(List.of(aliases)));
        a.setS3Key("binaries/" + tool + "/" + version + "/" + os + "-" + arch + "/" + tool + "-" + version);
        a.setFileName(tool + "-" + version);
        a.setSizeBytes(1234);
        a.setSha256("a".repeat(64));
        a.setKind(ArtifactKind.ELF);
        a.setStatus(ArtifactStatus.APPROVED);
        a.setCreatedAt(Instant.now());
        return a;
    }

    public static Artifact discovered(String tool, String version) {
        Artifact a = artifact(tool, version, "linux", "amd64");
        a.setStatus(ArtifactStatus.DISCOVERED);
        return a;
    }

    public static Agent agent(long id, String name) {
        Agent a = new Agent();
        a.setId(id);
        a.setName(name);
        a.setTokenHash("h".repeat(64));
        a.setTokenPrefix("gfr_test");
        a.setCreatedAt(Instant.now());
        return a;
    }
}
