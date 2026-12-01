package com.playslot.identity.application.port.in;

import java.util.List;
import java.util.UUID;

public interface ManageAccountProfile {
    View read(UUID accountId);
    boolean rename(UUID accountId, String displayName);
    boolean changePassword(UUID accountId, String currentPassword, String newPassword);

    record View(UUID accountId, List<String> platformRoles, String displayName, String email, boolean emailVerified) {}
}
