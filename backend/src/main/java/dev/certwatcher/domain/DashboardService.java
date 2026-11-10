package dev.certwatcher.domain;

import dev.certwatcher.check.CheckResult;
import dev.certwatcher.check.CheckResultRepository;
import dev.certwatcher.check.StatusRule;
import java.time.Clock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DashboardService {

    private final DomainRepository domains;
    private final CheckResultRepository results;
    private final Clock clock;

    public DashboardService(DomainRepository domains, CheckResultRepository results, Clock clock) {
        this.domains = domains;
        this.results = results;
        this.clock = clock;
    }

    // NAIVE VERSION (deliberately): one query for the page, then one query per domain for its latest result.
    @Transactional(readOnly = true)
    public PageResponse<DomainView> list(long userId, Pageable pageable) {
        Page<Domain> page = domains.findByUserIdOrderByHostname(userId, pageable);
        var items = page.getContent().stream().map(d -> {
            CheckResult latest = results.findFirstByDomainIdOrderByIdDesc(d.getId()).orElse(null);
            DomainRow row = latest == null
                    ? new DomainRow(d.getId(), d.getHostname(), d.getPort(), null, null, null, null)
                    : new DomainRow(d.getId(), d.getHostname(), d.getPort(), latest.getStatus(), latest.getNotAfter(),
                            latest.getIssuer(), latest.getCheckedAt());
            return toView(row);
        }).toList();
        return new PageResponse<>(items, page.getNumber(), page.getSize(), page.getTotalElements());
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
