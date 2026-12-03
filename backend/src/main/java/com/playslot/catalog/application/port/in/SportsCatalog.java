package com.playslot.catalog.application.port.in;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SportsCatalog {
    List<Sport> list();
    List<Sport> listEnabled();
    Optional<Sport> find(UUID id);
    Optional<Sport> create(String code, String name);
    Optional<Sport> update(UUID id, String name, Boolean enabled);

    record Sport(UUID id, String code, String name, boolean enabled) {}
}
