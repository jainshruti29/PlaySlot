package com.playslot.identity.application.port.in;

import java.util.UUID;

public interface GrantPartnerRole {
    boolean grant(UUID applicant, UUID reviewer);
}
