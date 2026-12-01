package tech.wenisch.gofer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who may reach what: the open pages, the admin UI, and the agent endpoints. */
class SecurityBoundariesIntegrationTest extends IntegrationTestSupport {

    @Autowired
    MockMvc mvc;

    @Test
    void healthLoginAndTheAgentCardAreOpen() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/login")).andExpect(status().isOk());
        mvc.perform(get("/.well-known/agent-card.json")).andExpect(status().isOk())
                .andExpect(jsonPath("$.protocolVersion").value("0.3.0"))
                .andExpect(jsonPath("$.name").value("Gofer"))
                .andExpect(jsonPath("$.skills[*].id").value(org.hamcrest.Matchers.hasItems("request-binary", "search-binaries")))
                .andExpect(jsonPath("$.securitySchemes.bearer.scheme").value("bearer"))
                .andExpect(jsonPath("$.url").value(org.hamcrest.Matchers.endsWith("/a2a")));
    }

    @Test
    void thePagesNeedALogin() throws Exception {
        for (String path : new String[]{"/", "/catalog", "/agents", "/stats", "/connect", "/api/admin/status"}) {
            mvc.perform(get(path)).andExpect(status().isFound())
                    .andExpect(result -> org.assertj.core.api.Assertions
                            .assertThat(result.getResponse().getRedirectedUrl()).endsWith("/login"));
        }
    }

    @Test
    void anAdminSeesThePages() throws Exception {
        for (String path : new String[]{"/", "/catalog", "/agents", "/stats", "/connect"}) {
            mvc.perform(get(path).with(user("admin").roles("ADMIN"))).andExpect(status().isOk());
        }
    }

    @Test
    void theAdminApiNeedsTheAdminRoleAndACsrfToken() throws Exception {
        mvc.perform(get("/api/admin/status").with(user("bob").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/status").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.bucket").value("test"));
        mvc.perform(post("/api/admin/agents").with(user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/agents").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"" + unique("csrf") + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").value(org.hamcrest.Matchers.startsWith("gfr_")));
    }

    @Test
    void agentEndpointsRejectMissingAndWrongTokens() throws Exception {
        for (String path : new String[]{"/mcp", "/a2a"}) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized()).andExpect(header().string("WWW-Authenticate", "Bearer realm=\"gofer\""));
            mvc.perform(post(path).header("Authorization", "Bearer gfr_wrong").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void anAdminLoginIsNotAnAgentCredential() throws Exception {
        // Even when an admin identity is present, the agent endpoints want the AGENT role.
        mvc.perform(post("/a2a").with(user("admin").roles("ADMIN")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void downloadsNeedATokenOrASignature() throws Exception {
        mvc.perform(get("/dl/1/anything")).andExpect(status().isForbidden());
        mvc.perform(get("/dl/1/anything?exp=99999999999&a=0&c=DIRECT&r=0&sig=forged")).andExpect(status().isForbidden());
    }

    @Test
    void thePrometheusEndpointIsOffUnlessSwitchedOn() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isNotFound());
    }
}
