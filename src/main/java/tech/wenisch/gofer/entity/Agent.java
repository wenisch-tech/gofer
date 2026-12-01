package tech.wenisch.gofer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** An agent (or any other client) that is allowed to talk to Gofer, identified by its API token. */
@Entity
@Table(name = "agent")
@Getter
@Setter
@NoArgsConstructor
public class Agent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String name;

    @Column(length = 1000)
    private String description;

    /** SHA-256 of the token; the token itself is shown once and never stored. */
    @Column(nullable = false, unique = true, length = 64)
    private String tokenHash;

    /** First characters of the token, so an admin can tell tokens apart. */
    @Column(nullable = false, length = 24)
    private String tokenPrefix;

    private boolean enabled = true;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant lastSeenAt;
}
