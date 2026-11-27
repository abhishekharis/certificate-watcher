package dev.certwatcher.domain;

import dev.certwatcher.check.CheckStatus;
import dev.certwatcher.check.StatusRule;
import java.time.Clock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DashboardService {

    private final DomainRepository domains;
    private final Clock clock;

    public DashboardService(DomainRepository domains, Clock clock) {
        this.domains = domains;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<DomainView> list(long userId, Pageable pageable) {
        Page<DomainRow> page = domains.findDashboardRows(userId, pageable);
        return new PageResponse<>(page.getContent().stream().map(this::toView).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements());
    }

    DomainView toView(DomainRow row) {
        if (row.status() == null) {
            return new DomainView(row.id(), row.hostname(), row.port(), "PENDING", null, null, null, null, null);
        }
        Long days = row.notAfter() == null ? null : StatusRule.daysRemaining(row.notAfter(), clock);
        // The stored status is from check time. For a certificate we know the expiry of, recompute it now so the
        // status never disagrees with "days left" (e.g. "OK" next to -3 days when a daily run was missed).
        String status = row.notAfter() == null || row.status() == CheckStatus.UNREACHABLE
                ? row.status().name()
                : StatusRule.statusFor(row.notAfter(), clock).name();
        return new DomainView(row.id(), row.hostname(), row.port(), status, days,
                row.notAfter(), row.issuer(), row.checkedAt(),
                row.status() == CheckStatus.UNREACHABLE ? row.errorMessage() : null);
    }
}
