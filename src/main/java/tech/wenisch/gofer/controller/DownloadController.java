package tech.wenisch.gofer.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import tech.wenisch.gofer.config.AgentPrincipal;
import tech.wenisch.gofer.config.AgentTokenAuthenticationFilter;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.DownloadChannel;
import tech.wenisch.gofer.entity.DownloadOutcome;
import tech.wenisch.gofer.service.AgentService;
import tech.wenisch.gofer.service.CatalogService;
import tech.wenisch.gofer.service.DownloadService;
import tech.wenisch.gofer.service.DownloadTracker;
import tech.wenisch.gofer.service.S3Storage;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Streams a binary from the bucket to an agent. The agent cannot reach S3 itself, so Gofer proxies it.
 * Access is either a bearer token or the signed link from the download instructions.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class DownloadController {

    private final CatalogService catalog;
    private final S3Storage storage;
    private final DownloadService downloads;
    private final DownloadTracker tracker;
    private final AgentService agents;

    @GetMapping("/dl/{id}/{fileName}")
    public void download(@PathVariable Long id, @PathVariable String fileName,
                         @RequestParam(required = false) Long exp,
                         @RequestParam(name = "a", required = false, defaultValue = "0") long agentId,
                         @RequestParam(name = "c", required = false, defaultValue = "DIRECT") String channel,
                         @RequestParam(name = "r", required = false, defaultValue = "0") long requestId,
                         @RequestParam(required = false) String sig,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {

        Agent agent;
        DownloadChannel ch = DownloadChannel.DIRECT;
        long reqId = 0;
        Object bearer = request.getAttribute(AgentTokenAuthenticationFilter.ATTRIBUTE);
        if (bearer instanceof AgentPrincipal principal) {
            agent = agents.find(principal.id()).orElse(null);
        } else if (exp != null && sig != null && downloads.verify(id, exp, agentId, channel, requestId, sig)) {
            agent = agentId == 0 ? null : agents.find(agentId).orElse(null);
            ch = parseChannel(channel);
            reqId = requestId;
        } else {
            response.sendError(HttpStatus.FORBIDDEN.value(), "The download link is invalid or has expired");
            return;
        }

        Artifact artifact = catalog.find(id).filter(Artifact::isServable).orElse(null);
        if (artifact == null || !artifact.getFileName().equals(fileName)) {
            response.sendError(HttpStatus.NOT_FOUND.value(), "No such binary");
            return;
        }

        DownloadTracker.Attempt attempt = new DownloadTracker.Attempt(agent, artifact, reqId, ch,
                remoteAddress(request), request.getHeader("User-Agent"), Instant.now());
        boolean head = "HEAD".equalsIgnoreCase(request.getMethod());

        ResponseInputStream<GetObjectResponse> object;
        try {
            object = storage.open(artifact.getS3Key());
        } catch (RuntimeException e) {
            log.warn("Cannot open {}: {}", artifact.getS3Key(), e.getMessage());
            if (!head) {
                tracker.record(attempt, 0, DownloadOutcome.FAILED);
            }
            response.sendError(HttpStatus.BAD_GATEWAY.value(), "The bucket could not deliver the file");
            return;
        }

        long length = object.response().contentLength() == null ? artifact.getSizeBytes() : object.response().contentLength();
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/octet-stream");
        response.setContentLengthLong(length);
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''"
                + URLEncoder.encode(artifact.getFileName(), StandardCharsets.UTF_8).replace("+", "%20"));
        response.setHeader("Accept-Ranges", "none");
        response.setHeader("Cache-Control", "private, no-store");
        if (artifact.getSha256() != null) {
            response.setHeader("X-Checksum-SHA256", artifact.getSha256());
        }

        if (head) {
            object.abort();
            return;
        }

        long sent = 0;
        DownloadOutcome outcome = DownloadOutcome.COMPLETED;
        try (object) {
            OutputStream out = response.getOutputStream();
            byte[] buffer = new byte[128 * 1024];
            int n;
            while ((n = object.read(buffer)) >= 0) {
                out.write(buffer, 0, n);
                sent += n;
            }
            out.flush();
            if (sent < length) {
                outcome = DownloadOutcome.FAILED;
            }
        } catch (IOException e) {
            // Usually the client hung up; either way the transfer did not finish.
            outcome = DownloadOutcome.ABORTED;
            log.debug("Download of {} aborted after {} bytes: {}", artifact.getFileName(), sent, e.getMessage());
        } finally {
            tracker.record(attempt, sent, outcome);
        }
    }

    private static DownloadChannel parseChannel(String value) {
        try {
            return DownloadChannel.valueOf(value);
        } catch (IllegalArgumentException e) {
            return DownloadChannel.DIRECT;
        }
    }

    private static String remoteAddress(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
