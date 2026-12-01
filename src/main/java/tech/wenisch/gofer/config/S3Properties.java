package tech.wenisch.gofer.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Connection to the bucket that stores the binaries, bound from {@code s3.*}. */
@Data
@Component
@ConfigurationProperties(prefix = "s3")
public class S3Properties {

    private String accessKey = "";
    private String secretKey = "";
    private String endpointUrl = "";
    private String region = "us-east-1";
    private String bucket = "gofer";
    /** Key prefix under which binaries live; no leading or trailing slash. */
    private String prefix = "binaries";
    private boolean createBucket = true;
    private boolean insecureSkipTlsVerify = true;

    public String normalizedPrefix() {
        String p = prefix == null ? "" : prefix.trim();
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }
}
