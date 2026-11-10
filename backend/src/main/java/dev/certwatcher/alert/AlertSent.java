package dev.certwatcher.alert;

import dev.certwatcher.domain.Domain;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "alerts_sent")
public class AlertSent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "domain_id", nullable = false)
    private Domain domain;

    @Column(name = "cert_not_after", nullable = false)
    private Instant certNotAfter;

    @Column(name = "threshold_days", nullable = false)
    private int thresholdDays;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt;

    protected AlertSent() {}

    public AlertSent(Domain domain, Instant certNotAfter, int thresholdDays, Instant sentAt) {
        this.domain = domain;
        this.certNotAfter = certNotAfter;
        this.thresholdDays = thresholdDays;
        this.sentAt = sentAt;
    }

    public Long getId() { return id; }
    public Domain getDomain() { return domain; }
    public Instant getCertNotAfter() { return certNotAfter; }
    public int getThresholdDays() { return thresholdDays; }
    public Instant getSentAt() { return sentAt; }

    @Override
    public boolean equals(Object o) {
        return o instanceof AlertSent other && id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() { return getClass().hashCode(); }

    @Override
    public String toString() { return "AlertSent{id=" + id + ", thresholdDays=" + thresholdDays + "}"; }
}
