package dev.certwatcher.domain;

import dev.certwatcher.auth.User;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "domains")
public class Domain {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false)
    private String hostname;

    @Column(nullable = false)
    private int port;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Domain() {}

    public Domain(User user, String hostname, int port) {
        this.user = user;
        this.hostname = hostname;
        this.port = port;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public String getHostname() { return hostname; }
    public int getPort() { return port; }
    public Instant getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        return o instanceof Domain other && id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() { return getClass().hashCode(); }

    @Override
    public String toString() { return "Domain{id=" + id + ", hostname=" + hostname + ", port=" + port + "}"; }
}
