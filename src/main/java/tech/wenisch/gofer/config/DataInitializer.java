package tech.wenisch.gofer.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import tech.wenisch.gofer.entity.UserRole;
import tech.wenisch.gofer.repository.AppUserRepository;
import tech.wenisch.gofer.service.S3Storage;
import tech.wenisch.gofer.service.UserService;

/** On first start: the default administrator, and a look at the bucket so problems show in the log early. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private final AppUserRepository userRepository;
    private final UserService userService;
    private final AuthenticationProperties authenticationProperties;
    private final S3Storage storage;

    @Value("${app.admin.email:admin@gofer.local}")
    private String adminEmail;

    @Value("${app.admin.password:admin}")
    private String adminPassword;

    @Override
    public void run(ApplicationArguments args) {
        initDefaultAdmin();
        if (storage.ensureBucket()) {
            log.info("Using bucket '{}' with prefix '{}'", storage.bucket(), storage.prefix());
        } else {
            log.warn("The bucket is not reachable yet; uploads and downloads fail until S3_* is configured correctly");
        }
    }

    private void initDefaultAdmin() {
        if (authenticationProperties.isDisabled()) {
            log.info("Authentication is disabled; skipping default administrator creation");
            return;
        }
        if (userRepository.count() != 0) {
            return;
        }
        log.warn("No users found. Creating default admin user: {}", adminEmail);
        log.warn("*** SECURITY WARNING: Change the default admin password immediately (ADMIN_PASSWORD)! ***");
        userService.createUser(adminEmail, adminPassword, UserRole.ADMIN);
    }
}
