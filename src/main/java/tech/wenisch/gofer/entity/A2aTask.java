package tech.wenisch.gofer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** An A2A task; it mirrors the state of the binary request it was created for. */
@Entity
@Table(name = "a2a_task")
@Getter
@Setter
@NoArgsConstructor
public class A2aTask {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String contextId;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "request_id")
    private BinaryRequest request;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "agent_id")
    private Agent agent;

    /** Set when the request was answered immediately because the binary was already approved. */
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "artifact_id")
    private Artifact artifact;

    @Column(nullable = false)
    private Instant createdAt;
}
