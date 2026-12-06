package com.playslot.administration.application;

import java.util.Objects;
import java.util.UUID;

import com.playslot.administration.application.port.in.SupportCases;
import com.playslot.administration.application.port.out.SupportCaseStore;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ManageSupportCases implements SupportCases {
    private static final String CUSTOMER = "CUSTOMER";
    private static final String ADMIN = "ADMIN";
    private static final String SELF = "@resourceAccess.isCustomerOwner(authentication, #actorId)";
    private static final String ADMIN_SELF = "hasRole('ADMIN') && @resourceAccess.isSelf(authentication, #actorId)";
    private final SupportCaseStore cases;

    ManageSupportCases(SupportCaseStore cases) {
        this.cases = cases;
    }

    @Override
    @PreAuthorize(SELF)
    public Case create(UUID actorId, Create input, String key) {
        if (!cases.canCreate(actorId, input)) throw new Rejected(Failure.MISSING);
        var inserted = cases.insert(UUID.randomUUID(), input, key);
        if (inserted.isPresent()) {
            var created = inserted.get();
            cases.audit(created.id(), actorId, CUSTOMER, "CREATED", null, null);
            return created;
        }
        return cases.byKey(input.bookingId(), key)
            .filter(existing -> existing.category() == input.category()
                && Objects.equals(existing.paymentId(), input.paymentId())
                && existing.subject().equals(input.subject()) && existing.description().equals(input.description()))
            .orElseThrow(() -> new Rejected(Failure.CONFLICT));
    }

    @Override
    @PreAuthorize(SELF)
    @Transactional(readOnly = true)
    public Page<Case> customerList(UUID actorId, int page, int size) {
        return Page.from(cases.list(actorId, page * size, size + 1), size);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<Case> adminList(int page, int size) {
        return Page.from(cases.list(null, page * size, size + 1), size);
    }

    @Override
    @PreAuthorize(SELF)
    @Transactional(readOnly = true)
    public Case customerCase(UUID actorId, UUID caseId) {
        return require(caseId, actorId, false);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Case adminCase(UUID caseId) {
        return require(caseId, null, false);
    }

    @Override
    @PreAuthorize(SELF)
    @Transactional(readOnly = true)
    public Page<Entry> customerHistory(UUID actorId, UUID caseId, int page, int size) {
        require(caseId, actorId, false);
        return Page.from(cases.history(caseId, false, page * size, size + 1), size);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<Entry> adminHistory(UUID caseId, int page, int size) {
        require(caseId, null, false);
        return Page.from(cases.history(caseId, true, page * size, size + 1), size);
    }

    @Override
    @PreAuthorize(SELF)
    public void customerComment(UUID actorId, UUID caseId, String message, String key) {
        comment(require(caseId, actorId, true), actorId, CUSTOMER, message, key);
    }

    @Override
    @PreAuthorize(ADMIN_SELF)
    public void adminComment(UUID actorId, UUID caseId, String message, String key) {
        comment(require(caseId, null, true), actorId, ADMIN, message, key);
    }

    @Override
    @PreAuthorize(ADMIN_SELF)
    public Case changeStatus(UUID actorId, UUID caseId, Status target, long expectedVersion) {
        var current = require(caseId, null, true);
        if (current.version() != expectedVersion || !allowed(current.status(), target)) {
            throw new Rejected(Failure.CONFLICT);
        }
        var changed = cases.setStatus(caseId, target);
        cases.audit(caseId, actorId, ADMIN, "STATUS_CHANGED", current.status(), target);
        return changed;
    }

    private Case require(UUID caseId, UUID customer, boolean lock) {
        return cases.find(caseId, customer, lock).orElseThrow(() -> new Rejected(Failure.MISSING));
    }

    private void comment(Case current, UUID actor, String role, String message, String key) {
        var existing = cases.commentByKey(current.id(), actor, key);
        if (existing.isPresent() && existing.get().equals(message)) return;
        if (existing.isPresent() || current.status() == Status.CLOSED
                || !cases.comment(current.id(), actor, role, message, key)) throw new Rejected(Failure.CONFLICT);
    }

    private static boolean allowed(Status current, Status target) {
        return switch (current) {
            case OPEN -> target == Status.IN_PROGRESS || target == Status.RESOLVED;
            case IN_PROGRESS -> target == Status.RESOLVED;
            case RESOLVED -> target == Status.IN_PROGRESS || target == Status.CLOSED;
            case CLOSED -> false;
        };
    }
}
