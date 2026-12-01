package tech.wenisch.gofer.service;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.Test;
import tech.wenisch.gofer.entity.ArtifactKind;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class ArtifactInspectorTest {

    private final ArtifactInspector inspector = new ArtifactInspector();

    private ArtifactInspector.Inspection inspect(String name, byte[] bytes) {
        return inspector.inspect(name, () -> new ByteArrayInputStream(bytes));
    }

    private static byte[] elf(int machine, boolean bigEndian) {
        byte[] b = new byte[64];
        b[0] = 0x7F; b[1] = 'E'; b[2] = 'L'; b[3] = 'F'; b[4] = 2; b[5] = (byte) (bigEndian ? 2 : 1);
        if (bigEndian) {
            b[18] = (byte) (machine >> 8); b[19] = (byte) machine;
        } else {
            b[18] = (byte) machine; b[19] = (byte) (machine >> 8);
        }
        return b;
    }

    @Test
    void readsElfArchitecture() {
        assertThat(inspect("a", elf(0x3E, false))).satisfies(i -> {
            assertThat(i.kind()).isEqualTo(ArtifactKind.ELF);
            assertThat(i.os()).isEqualTo("linux");
            assertThat(i.arch()).isEqualTo("amd64");
        });
        assertThat(inspect("a", elf(0xB7, false)).arch()).isEqualTo("arm64");
        assertThat(inspect("a", elf(0xB7, true)).arch()).as("big endian").isEqualTo("arm64");
        assertThat(inspect("a", elf(0x28, false)).arch()).isEqualTo("arm");
        assertThat(inspect("a", elf(0x999, false)).arch()).as("unknown machine").isEqualTo("any");
    }

    @Test
    void readsMachOArchitecture() {
        byte[] arm = {(byte) 0xCF, (byte) 0xFA, (byte) 0xED, (byte) 0xFE, 0x0C, 0x00, 0x00, 0x01, 0, 0, 0, 0};
        byte[] intel = {(byte) 0xCF, (byte) 0xFA, (byte) 0xED, (byte) 0xFE, 0x07, 0x00, 0x00, 0x01, 0, 0, 0, 0};
        assertThat(inspect("tool", arm)).satisfies(i -> {
            assertThat(i.kind()).isEqualTo(ArtifactKind.MACHO);
            assertThat(i.os()).isEqualTo("darwin");
            assertThat(i.arch()).isEqualTo("arm64");
        });
        assertThat(inspect("tool", intel).arch()).isEqualTo("amd64");
    }

    @Test
    void readsPortableExecutableArchitecture() {
        byte[] b = new byte[256];
        b[0] = 'M'; b[1] = 'Z'; b[0x3C] = (byte) 0x80;
        b[0x80] = 'P'; b[0x81] = 'E';
        b[0x84] = 0x64; b[0x85] = (byte) 0x86;
        assertThat(inspect("tool.exe", b)).satisfies(i -> {
            assertThat(i.kind()).isEqualTo(ArtifactKind.PE);
            assertThat(i.os()).isEqualTo("windows");
            assertThat(i.arch()).isEqualTo("amd64");
        });
    }

    @Test
    void recognisesScriptsAndReadsTheInterpreterLine() {
        var i = inspect("run", "#!/usr/bin/env python3\nprint('x')\n".getBytes(StandardCharsets.UTF_8));
        assertThat(i.kind()).isEqualTo(ArtifactKind.SCRIPT);
        assertThat(i.os()).isEqualTo("any");
        assertThat(i.shebang()).isEqualTo("#!/usr/bin/env python3");
    }

    @Test
    void doesNotMistakeAJavaClassForAMachOBinary() {
        byte[] javaClass = {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 65, 0, 0, 0, 0};
        assertThat(inspect("Main.class", javaClass).kind()).isEqualTo(ArtifactKind.UNKNOWN);
    }

    @Test
    void listsATarGzAndFindsTheExecutables() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GzipCompressorOutputStream(out))) {
            add(tar, "apache-maven-3.9.6/bin/mvn", 0755, "#!/bin/sh");
            add(tar, "apache-maven-3.9.6/bin/mvnDebug", 0755, "#!/bin/sh");
            add(tar, "apache-maven-3.9.6/bin/README.txt", 0644, "docs");
            add(tar, "apache-maven-3.9.6/lib/maven-core.jar", 0644, "jar");
        }
        var i = inspect("apache-maven-3.9.6-bin.tar.gz", out.toByteArray());
        assertThat(i.kind()).isEqualTo(ArtifactKind.TAR_GZ);
        assertThat(i.topLevelDirectory()).isEqualTo("apache-maven-3.9.6");
        assertThat(i.executables()).containsExactly("mvn", "mvnDebug");
        assertThat(i.entries()).hasSize(4);
    }

    private static void add(TarArchiveOutputStream tar, String name, int mode, String content) throws IOException {
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        TarArchiveEntry entry = new TarArchiveEntry(name);
        entry.setSize(data.length);
        entry.setMode(mode);
        tar.putArchiveEntry(entry);
        tar.write(data);
        tar.closeArchiveEntry();
    }

    @Test
    void tellsAJarFromAZip() throws IOException {
        ByteArrayOutputStream jar = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(jar)) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("app/Main.class"));
            zip.write(1);
        }
        var j = inspect("tool.bin", jar.toByteArray());
        assertThat(j.kind()).as("by content, not by name").isEqualTo(ArtifactKind.JAR);
        assertThat(j.os()).isEqualTo("any");

        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(plain)) {
            zip.putNextEntry(new ZipEntry("tool-linux-amd64/bin/tool"));
            zip.write(1);
        }
        var z = inspect("tool-linux-amd64.zip", plain.toByteArray());
        assertThat(z.kind()).isEqualTo(ArtifactKind.ZIP);
        assertThat(z.os()).as("platform from the file name").isEqualTo("linux");
        assertThat(z.arch()).isEqualTo("amd64");
    }

    @Test
    void survivesTruncatedAndEmptyInput() {
        assertThat(inspect("x", new byte[0]).kind()).isEqualTo(ArtifactKind.UNKNOWN);
        assertThat(inspect("x.tar.gz", new byte[]{0x1F, (byte) 0x8B, 8, 0}).kind()).isEqualTo(ArtifactKind.TAR_GZ);
        var broken = inspector.inspect("x", () -> {
            throw new IOException("boom");
        });
        assertThat(broken.kind()).isEqualTo(ArtifactKind.UNKNOWN);
    }
}
