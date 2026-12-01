package com.playslot.catalog.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.catalog.application.port.in.SportsCatalog.Sport;

public interface SportStore {
    List<Sport> list();
    Optional<Sport> find(UUID id);
    Optional<Sport> insert(UUID id, String code, String name, Instant now);
    Optional<Sport> update(UUID id, String name, Boolean enabled, Instant now);
}
