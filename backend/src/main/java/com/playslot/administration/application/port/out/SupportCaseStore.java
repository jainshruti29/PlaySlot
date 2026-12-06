package com.playslot.administration.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.administration.application.port.in.SupportCases.Case;
import com.playslot.administration.application.port.in.SupportCases.Create;
import com.playslot.administration.application.port.in.SupportCases.Entry;
import com.playslot.administration.application.port.in.SupportCases.Status;

public interface SupportCaseStore {
    boolean canCreate(UUID customer, Create input);
    Optional<Case> insert(UUID id, Create input, String key);
    Optional<Case> byKey(UUID booking, String key);
    List<Case> list(UUID customer, int offset, int limit);
    Optional<Case> find(UUID id, UUID customer, boolean lock);
    List<Entry> history(UUID id, boolean showActor, int offset, int limit);
    void audit(UUID id, UUID actor, String role, String event, Status previous, Status next);
    boolean comment(UUID id, UUID actor, String role, String message, String key);
    Optional<String> commentByKey(UUID id, UUID actor, String key);
    Case setStatus(UUID id, Status status);
}
