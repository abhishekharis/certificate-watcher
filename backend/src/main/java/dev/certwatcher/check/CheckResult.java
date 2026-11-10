package dev.certwatcher.check;

import dev.certwatcher.domain.Domain;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "check_results")
public class CheckResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "domain_id", nullable = false)
    private Domain domain;

    @Column(name = "checked_at", nullable = false)
    private Instant checkedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CheckStatus status;

    @Column(name = "not_after")
    private Instant notAfter;

    private String issuer;
    private String subject;

    @Column(name = "error_message")
    private String errorMessage;

    protected CheckResult() {}

    public CheckResult(Domain domain, Instant checkedAt, CheckStatus status, Instant notAfter,
                       String issuer, String subject, String errorMessage) {
        this.domain = domain;
        this.checkedAt = checkedAt;
        this.status = status;
        this.notAfter = notAfter;
        this.issuer = issuer;
        this.subject = subject;
        this.errorMessage = errorMessage;
    }

    public Long getId() { return id; }
    public Domain getDomain() { return domain; }
    public Instant getCheckedAt() { return checkedAt; }
    public CheckStatus getStatus() { return status; }
    public Instant getNotAfter() { return notAfter; }
    public String getIssuer() { return issuer; }
    public String getSubject() { return subject; }
    public String getErrorMessage() { return errorMessage; }

    @Override
    public boolean equals(Object o) {
        return o instanceof CheckResult other && id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() { return getClass().hashCode(); }

    @Override
    public String toString() { return "CheckResult{id=" + id + ", status=" + status + ", notAfter=" + notAfter + "}"; }
}
