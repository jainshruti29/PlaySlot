package com.playslot.identity.application.port.out;

public interface IdentityRequestBudget {
    boolean allow(byte[] bucket, int limit);
}
