package com.playslot.catalog.api;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.playslot.catalog.application.port.in.SportsCatalog;
import com.playslot.catalog.application.port.in.SportsCatalog.Sport;
import com.playslot.shared.api.ApiProblemException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/sports")
class AdminSportsController {

    private static final Logger LOG = LoggerFactory.getLogger(AdminSportsController.class);
    private static final String NAME_PATTERN = "[^\\p{Cc}\\p{Cs}]+";
    private final SportsCatalog sports;

    AdminSportsController(SportsCatalog sports) {
        this.sports = sports;
    }

    @GetMapping
    ResponseEntity<List<Sport>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sports.list());
    }

    @GetMapping("/{id}")
    ResponseEntity<Sport> get(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(sports.find(id).orElseThrow(AdminSportsController::missing));
    }

    @PostMapping(consumes = "application/json")
    ResponseEntity<Sport> create(@Valid @RequestBody Create input, Authentication actor) {
        var sport = sports.create(input.code(), input.name()).orElseThrow(() ->
            new ApiProblemException(HttpStatus.CONFLICT, "SPORT_CODE_EXISTS", "A sport already uses this code."));
        LOG.info("Sport created actor={} sportId={}", actor.getName(), sport.id());
        return ResponseEntity.created(URI.create("/api/v1/admin/sports/" + sport.id()))
            .cacheControl(CacheControl.noStore()).body(sport);
    }

    @PatchMapping(path = "/{id}", consumes = "application/json")
    ResponseEntity<Sport> update(@PathVariable UUID id, @Valid @RequestBody Update input, Authentication actor) {
        if (input.name() == null && input.enabled() == null) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Supply name or enabled.");
        }
        var sport = sports.update(id, input.name(), input.enabled()).orElseThrow(AdminSportsController::missing);
        LOG.info("Sport updated actor={} sportId={}", actor.getName(), id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sport);
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> disable(@PathVariable UUID id, Authentication actor) {
        sports.update(id, null, false).orElseThrow(AdminSportsController::missing);
        LOG.info("Sport disabled actor={} sportId={}", actor.getName(), id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static ApiProblemException missing() {
        return new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The sport was not found.");
    }

    record Create(
        @NotBlank @Size(max = 40) @Pattern(regexp = "[a-z][a-z0-9]*(-[a-z0-9]+)*") String code,
        @NotBlank @Size(max = 100) @Pattern(regexp = NAME_PATTERN) String name
    ) {
        Create { name = name == null ? null : name.strip(); }

        @JsonAnySetter public void rejectUnknown(String field, Object ignored) {
            throw new IllegalArgumentException("Unexpected sport field.");
        }
    }

    record Update(@Size(max = 100) @Pattern(regexp = NAME_PATTERN) String name, Boolean enabled) {
        Update { name = name == null ? null : name.strip(); }

        @JsonAnySetter public void rejectUnknown(String field, Object ignored) {
            throw new IllegalArgumentException("Unexpected sport field.");
        }
    }
}
