package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.repository.AgentRepository;
import tech.wenisch.gofer.util.Names;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/** Creates agents, issues their API tokens and recognises them again. */
@Service
@RequiredArgsConstructor
public class AgentService {

    public static final String TOKEN_PREFIX = "gfr_";
    private static final Duration LAST_SEEN_GRANULARITY = Duration.ofSeconds(60);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AgentRepository agents;

    /** The agent that was created, together with its token - the only time the token is available. */
    public record IssuedToken(Agent agent, String token) {
    }

    @Transactional(readOnly = true)
    public List<Agent> list() {
        return agents.findAllByOrderByNameAsc();
    }

    @Transactional(readOnly = true)
    public Optional<Agent> find(Long id) {
        return agents.findById(id);
    }

    @Transactional
    public IssuedToken create(String name, String description) {
        String clean = Names.clean(name, 100);
        if (clean == null || clean.isBlank()) {
            throw new IllegalArgumentException("An agent needs a name");
        }
        if (agents.existsByNameIgnoreCase(clean)) {
            throw new IllegalArgumentException("An agent called '" + clean + "' already exists");
        }
        Agent agent = new Agent();
        agent.setName(clean);
        agent.setDescription(Names.clean(description, 1000));
        agent.setCreatedAt(Instant.now());
        String token = newToken();
        applyToken(agent, token);
        return new IssuedToken(agents.save(agent), token);
    }

    @Transactional
    public IssuedToken rotate(Long id) {
        Agent agent = require(id);
        String token = newToken();
        applyToken(agent, token);
        return new IssuedToken(agents.save(agent), token);
    }

    @Transactional
    public Agent setEnabled(Long id, boolean enabled) {
        Agent agent = require(id);
        agent.setEnabled(enabled);
        return agents.save(agent);
    }

    @Transactional
    public void delete(Long id) {
        agents.delete(require(id));
    }

    /** The enabled agent that owns this token, if any. */
    @Transactional
    public Optional<Agent> authenticate(String rawToken) {
        if (rawToken == null || !rawToken.startsWith(TOKEN_PREFIX)) {
            return Optional.empty();
        }
        Optional<Agent> found = agents.findByTokenHash(hash(rawToken)).filter(Agent::isEnabled);
        found.ifPresent(agent -> {
            Instant now = Instant.now();
            if (agent.getLastSeenAt() == null
                    || Duration.between(agent.getLastSeenAt(), now).compareTo(LAST_SEEN_GRANULARITY) > 0) {
                agent.setLastSeenAt(now);
                agents.save(agent);
            }
        });
        return found;
    }

    private Agent require(Long id) {
        return agents.findById(id).orElseThrow(() -> new IllegalArgumentException("No agent with id " + id));
    }

    private static void applyToken(Agent agent, String token) {
        agent.setTokenHash(hash(token));
        agent.setTokenPrefix(token.substring(0, Math.min(token.length(), 12)));
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
