package tech.wenisch.gofer.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import tech.wenisch.gofer.service.RequestService;

import java.util.List;
import java.util.Optional;

/** Values every page of the web UI needs. */
@ControllerAdvice
public class GlobalModelAttributes {

    private static final String REPOSITORY_URL = "https://github.com/wenisch-tech/gofer";

    private final BuildProperties buildProperties;
    private final OidcProperties oidcProperties;
    private final AuthenticationProperties authenticationProperties;
    private final RequestService requests;

    public GlobalModelAttributes(ObjectProvider<BuildProperties> buildPropertiesProvider,
                                 OidcProperties oidcProperties,
                                 AuthenticationProperties authenticationProperties,
                                 RequestService requests) {
        this.buildProperties = buildPropertiesProvider.getIfAvailable();
        this.oidcProperties = oidcProperties;
        this.authenticationProperties = authenticationProperties;
        this.requests = requests;
    }

    @ModelAttribute("oidcEnabled")
    public boolean oidcEnabled() {
        return !authenticationProperties.isDisabled() && oidcProperties.isEnabled();
    }

    @ModelAttribute("authenticationDisabled")
    public boolean authenticationDisabled() {
        return authenticationProperties.isDisabled();
    }

    @ModelAttribute("oidcRequiredRole")
    public String oidcRequiredRole() {
        return oidcProperties.getRequiredRole();
    }

    @ModelAttribute("oidcProviders")
    public List<OidcProperties.LoginProviderView> oidcProviders() {
        return oidcProperties.getLoginProviders();
    }

    @ModelAttribute("isAdmin")
    public boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
    }

    @ModelAttribute("pendingCount")
    public long pendingCount(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
                && !"anonymousUser".equals(authentication.getName()) ? requests.pendingCount() : 0;
    }

    @ModelAttribute("basePath")
    public String basePath(HttpServletRequest request) {
        return request.getContextPath();
    }

    @ModelAttribute("appVersion")
    public String appVersion() {
        return Optional.ofNullable(buildProperties).map(BuildProperties::getVersion).orElse("dev");
    }

    @ModelAttribute("releasePageUrl")
    public String releasePageUrl() {
        return REPOSITORY_URL + "/releases";
    }

    @ModelAttribute("licensePageUrl")
    public String licensePageUrl() {
        return REPOSITORY_URL + "/blob/main/LICENSE";
    }

    @ModelAttribute("repositoryUrl")
    public String repositoryUrl() {
        return REPOSITORY_URL;
    }
}
