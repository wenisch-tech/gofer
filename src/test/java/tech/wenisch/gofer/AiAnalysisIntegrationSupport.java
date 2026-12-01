package tech.wenisch.gofer;

import org.springframework.beans.factory.annotation.Autowired;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.service.ArtifactAnalysisService;

import java.nio.charset.StandardCharsets;

/** Shared parts of the tests that run the artifact analysis against a stubbed model endpoint. */
abstract class AiAnalysisIntegrationSupport extends IntegrationTestSupport {

    static final String GOOD_ANSWER = """
            {"displayName": "Probe Pro",
             "summary": "Measures things precisely.",
             "capabilities": ["Measure", "Report"],
             "aliases": ["PROBE", "pp"],
             "usage": "chmod +x ./probe && ./probe --version",
             "requires": ["glibc>=2.31"]}""";

    @Autowired
    ArtifactAnalysisService analysis;

    /** An approved artifact whose bytes are in the mocked bucket, analysed right away. */
    Artifact analyse(String tool) {
        Artifact artifact = publish(tool, "1.0", "#!/bin/sh\necho hi\n".getBytes(StandardCharsets.UTF_8));
        analysis.analyze(artifact.getId());
        return catalog.find(artifact.getId()).orElseThrow();
    }
}
