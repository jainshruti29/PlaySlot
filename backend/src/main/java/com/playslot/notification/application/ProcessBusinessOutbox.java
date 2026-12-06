package com.playslot.notification.application;

import java.util.List;

import com.playslot.notification.application.port.in.PublishBusinessEvents;
import com.playslot.notification.application.port.in.ReadBusinessOutbox;
import com.playslot.notification.application.port.out.BusinessOutbox;
import com.playslot.notification.application.port.out.BusinessOutbox.Claim;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProcessBusinessOutbox implements PublishBusinessEvents, ReadBusinessOutbox {
    private static final Logger LOG = LoggerFactory.getLogger(ProcessBusinessOutbox.class);
    private static final int MAX_ATTEMPTS = 8;
    private final BusinessOutbox work;

    ProcessBusinessOutbox(BusinessOutbox work) {
        this.work = work;
    }

    @Override
    public void publishDue() {
        for (var claim : work.claimDue()) {
            if (Thread.currentThread().isInterrupted()) return;
            if (claim.attempts() > MAX_ATTEMPTS) {
                fail(claim, "LEASE_EXHAUSTED", true);
                continue;
            }
            try {
                work.publish(claim);
            } catch (DataAccessException failure) {
                fail(claim, "PUBLICATION_ERROR", claim.attempts() >= MAX_ATTEMPTS);
            }
        }
    }

    private void fail(Claim claim, String code, boolean terminal) {
        if (work.recordFailure(claim, code, terminal) && terminal) {
            LOG.warn("Business outbox event failed eventId={} attempts={} code={}", claim.id(), claim.attempts(), code);
        }
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Status status(long before, int limit) {
        var counts = work.counts();
        var failures = work.failures(before, limit + 1);
        var page = failures.size() > limit ? List.copyOf(failures.subList(0, limit)) : failures;
        Long next = failures.size() > limit ? page.getLast().sequence() : null;
        return new Status(counts.pending(), counts.failed(), counts.oldestPendingAt(), page, next);
    }
}
