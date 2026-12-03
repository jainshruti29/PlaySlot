package com.playslot.catalog.application;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.catalog.application.port.in.SportsCatalog;
import com.playslot.catalog.application.port.out.SportStore;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

@Service
@PreAuthorize("@resourceAccess.isAdministrator(authentication)")
class ManageSports implements SportsCatalog {

    private final SportStore store;
    private final Clock clock;

    ManageSports(SportStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Override
    public List<Sport> list() {
        return store.list();
    }

    @Override
    @PreAuthorize("permitAll()")
    public List<Sport> listEnabled() {
        return store.list().stream().filter(Sport::enabled).toList();
    }

    @Override
    public Optional<Sport> find(UUID id) {
        return store.find(id);
    }

    @Override
    public Optional<Sport> create(String code, String name) {
        return store.insert(UUID.randomUUID(), code, name, clock.instant());
    }

    @Override
    public Optional<Sport> update(UUID id, String name, Boolean enabled) {
        return store.update(id, name, enabled, clock.instant());
    }
}
