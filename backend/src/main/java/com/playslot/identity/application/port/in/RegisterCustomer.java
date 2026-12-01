package com.playslot.identity.application.port.in;

public interface RegisterCustomer {
    boolean register(String email, String password);
}
