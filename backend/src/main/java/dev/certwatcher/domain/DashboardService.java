package dev.certwatcher.domain;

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
            return new DomainView(row.id(), row.hostname(), row.port(), "PENDING", null, null, null, null);
        }
        Long days = row.notAfter() == null ? null : StatusRule.daysRemaining(row.notAfter(), clock);
        return new DomainView(row.id(), row.hostname(), row.port(), row.status().name(), days,
                row.notAfter(), row.issuer(), row.checkedAt());
    }
}
