package tech.wenisch.gofer.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import tech.wenisch.gofer.config.S3Properties;
import tech.wenisch.gofer.util.LimitedInputStream;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Everything Gofer does against the bucket, in one place. */
@Slf4j
@Service
public class S3Storage {

    /** Files up to this size go up in a single PUT; larger ones use multipart. */
    private static final long SINGLE_PUT_LIMIT = 64L * 1024 * 1024;
    private static final long PART_SIZE = 16L * 1024 * 1024;

    private final S3Client s3;
    private final S3Properties props;

    public S3Storage(S3Client s3, S3Properties props) {
        this.s3 = s3;
        this.props = props;
    }

    public String bucket() {
        return props.getBucket();
    }

    public String prefix() {
        return props.normalizedPrefix();
    }

    /** The key a file gets when uploaded through Gofer. */
    public String keyFor(String toolName, String version, String os, String arch, String fileName) {
        String p = prefix();
        String tail = String.join("/", toolName, version.isBlank() ? "unversioned" : version, os + "-" + arch, fileName);
        return p.isEmpty() ? tail : p + "/" + tail;
    }

    /** Creates the bucket when it does not exist and creation is enabled. Never throws. */
    public boolean ensureBucket() {
        try {
            s3.headBucket(HeadBucketRequest.builder().bucket(bucket()).build());
            return true;
        } catch (NoSuchBucketException e) {
            return createBucket();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return createBucket();
            }
            log.warn("Cannot access bucket '{}': {} (HTTP {})", bucket(), e.awsErrorDetails() == null
                    ? e.getMessage() : e.awsErrorDetails().errorMessage(), e.statusCode());
            return false;
        } catch (RuntimeException e) {
            log.warn("Cannot reach S3 at '{}': {}", props.getEndpointUrl(), e.getMessage());
            return false;
        }
    }

    private boolean createBucket() {
        if (!props.isCreateBucket()) {
            log.warn("Bucket '{}' does not exist and S3_CREATE_BUCKET is false", bucket());
            return false;
        }
        try {
            s3.createBucket(CreateBucketRequest.builder().bucket(bucket()).build());
            log.info("Created bucket '{}'", bucket());
            return true;
        } catch (RuntimeException e) {
            log.warn("Cannot create bucket '{}': {}", bucket(), e.getMessage());
            return false;
        }
    }

    public boolean isReachable() {
        try {
            s3.headBucket(HeadBucketRequest.builder().bucket(bucket()).build());
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Uploads a local file and returns the ETag S3 reports. */
    public String upload(String key, Path file, long size, String contentType) throws IOException {
        if (size <= SINGLE_PUT_LIMIT) {
            var response = s3.putObject(PutObjectRequest.builder()
                    .bucket(bucket()).key(key).contentType(contentType).build(), RequestBody.fromFile(file));
            return stripQuotes(response.eTag());
        }
        return multipartUpload(key, file, size, contentType);
    }

    private String multipartUpload(String key, Path file, long size, String contentType) throws IOException {
        String uploadId = s3.createMultipartUpload(CreateMultipartUploadRequest.builder()
                .bucket(bucket()).key(key).contentType(contentType).build()).uploadId();
        List<CompletedPart> parts = new ArrayList<>();
        try {
            long position = 0;
            int partNumber = 1;
            while (position < size) {
                long offset = position;
                long length = Math.min(PART_SIZE, size - position);
                // Each part is streamed from the file when the request is sent (and again on a retry), so a
                // part never sits in memory: a gigabyte upload needs no more heap than a megabyte one.
                RequestBody body = RequestBody.fromContentProvider(() -> partStream(file, offset, length),
                        length, "application/octet-stream");
                var part = s3.uploadPart(UploadPartRequest.builder()
                        .bucket(bucket()).key(key).uploadId(uploadId).partNumber(partNumber).build(), body);
                parts.add(CompletedPart.builder().partNumber(partNumber).eTag(part.eTag()).build());
                position += length;
                partNumber++;
            }
            var done = s3.completeMultipartUpload(CompleteMultipartUploadRequest.builder()
                    .bucket(bucket()).key(key).uploadId(uploadId)
                    .multipartUpload(CompletedMultipartUpload.builder().parts(parts).build()).build());
            return stripQuotes(done.eTag());
        } catch (RuntimeException e) {
            try {
                s3.abortMultipartUpload(AbortMultipartUploadRequest.builder()
                        .bucket(bucket()).key(key).uploadId(uploadId).build());
            } catch (RuntimeException abortFailure) {
                log.warn("Could not abort multipart upload {} for {}", uploadId, key, abortFailure);
            }
            throw e;
        }
    }

    private static InputStream partStream(Path file, long offset, long length) {
        try {
            InputStream in = Files.newInputStream(file);
            in.skipNBytes(offset);
            return new LimitedInputStream(in, length);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public ResponseInputStream<GetObjectResponse> open(String key) {
        return s3.getObject(GetObjectRequest.builder().bucket(bucket()).key(key).build());
    }

    /** The first {@code length} bytes of an object (fewer when it is smaller). */
    public byte[] readHead(String key, int length) throws IOException {
        try (InputStream in = s3.getObject(GetObjectRequest.builder().bucket(bucket()).key(key)
                .range("bytes=0-" + (length - 1)).build())) {
            return in.readAllBytes();
        } catch (S3Exception e) {
            if (e.statusCode() == 416) { // empty object
                return new byte[0];
            }
            throw e;
        }
    }

    public Optional<HeadObjectResponse> head(String key) {
        try {
            return Optional.of(s3.headObject(HeadObjectRequest.builder().bucket(bucket()).key(key).build()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    public void delete(String key) {
        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket()).key(key).build());
    }

    /** Every object under the configured prefix. */
    public List<S3Object> list() {
        List<S3Object> all = new ArrayList<>();
        ListObjectsV2Request.Builder request = ListObjectsV2Request.builder().bucket(bucket());
        String p = prefix();
        if (!p.isEmpty()) {
            request.prefix(p + "/");
        }
        s3.listObjectsV2Paginator(request.build()).contents().forEach(all::add);
        return all;
    }

    private static String stripQuotes(String etag) {
        return etag == null ? null : etag.replace("\"", "");
    }
}
