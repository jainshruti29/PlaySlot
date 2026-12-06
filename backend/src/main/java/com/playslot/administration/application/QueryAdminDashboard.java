package com.playslot.administration.application;

import java.util.List;
import java.util.UUID;

import com.playslot.administration.application.port.in.ReadAdminDashboard;
import com.playslot.administration.application.port.out.AdminDashboardStore;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@PreAuthorize("hasRole('ADMIN') && @resourceAccess.isSelf(authentication, #actorId)")
@Transactional(isolation = Isolation.REPEATABLE_READ)
class QueryAdminDashboard implements ReadAdminDashboard {
    private final AdminDashboardStore store;

    QueryAdminDashboard(AdminDashboardStore store) {
        this.store = store;
    }

    @Override
    public Summary summary(UUID actorId) {
        var result = store.summary();
        store.audit(actorId, Section.SUMMARY, null);
        return result;
    }

    @Override
    public Page page(UUID actorId, Section section, int page, int size) {
        if (section == Section.SUMMARY || page < 0 || page > 10000 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Invalid dashboard page");
        }
        var entries = store.entries(section, page * size, size + 1);
        store.audit(actorId, section, page);
        return new Page(List.copyOf(entries.subList(0, Math.min(size, entries.size()))), page, size,
            entries.size() > size && page < 10000);
    }
}
