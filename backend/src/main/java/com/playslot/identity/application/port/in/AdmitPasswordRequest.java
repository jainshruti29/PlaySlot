package com.playslot.identity.application.port.in;

public interface AdmitPasswordRequest {
    boolean allowLogin(String email, String source);
    boolean allowRegistration(String email, String source);
}
