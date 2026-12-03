package com.playslot.catalog.api;

import java.util.List;
import java.util.UUID;

import com.playslot.catalog.application.port.in.SportsCatalog;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PublicSportsController {

    private final SportsCatalog catalog;

    PublicSportsController(SportsCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/api/v1/discovery/sports")
    List<Category> list() {
        return catalog.listEnabled().stream()
            .map(sport -> new Category(sport.id(), sport.name())).toList();
    }

    record Category(UUID id, String name) {}
}
