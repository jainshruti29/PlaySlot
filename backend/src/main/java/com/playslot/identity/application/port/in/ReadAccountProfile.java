package com.playslot.identity.application.port.in;

import java.util.List;
import java.util.UUID;

public interface ReadAccountProfile {
    View read(UUID accountId);

    record View(UUID accountId, List<String> platformRoles) {}
}
