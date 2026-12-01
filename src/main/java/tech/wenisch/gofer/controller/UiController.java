package tech.wenisch.gofer.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import tech.wenisch.gofer.config.GoferProperties;

/** The pages. They are shells: the data comes from {@code /api/admin} once the page has loaded. */
@Controller
public class UiController {

    private final GoferProperties props;

    public UiController(GoferProperties props) {
        this.props = props;
    }

    @GetMapping("/")
    public String inbox() {
        return "inbox";
    }

    @GetMapping("/catalog")
    public String catalog() {
        return "catalog";
    }

    @GetMapping("/agents")
    public String agents() {
        return "agents";
    }

    @GetMapping("/stats")
    public String stats() {
        return "stats";
    }

    @GetMapping("/connect")
    public String connect(HttpServletRequest request, Model model) {
        String configured = props.getPublicUrl();
        String base = configured != null && !configured.isBlank() ? configured
                : ServletUriComponentsBuilder.fromContextPath(request).build().toUriString();
        model.addAttribute("baseUrl", base.endsWith("/") ? base.substring(0, base.length() - 1) : base);
        return "connect";
    }

    @GetMapping("/login")
    public String login(@RequestParam(required = false) String error,
                        @RequestParam(required = false) String logout,
                        @RequestParam(required = false) String oidcError,
                        Model model) {
        model.addAttribute("loginError", error != null);
        model.addAttribute("loggedOut", logout != null);
        model.addAttribute("oidcError", oidcError != null);
        return "login";
    }

    @GetMapping("/access-denied")
    public String accessDenied() {
        return "access-denied";
    }
}
