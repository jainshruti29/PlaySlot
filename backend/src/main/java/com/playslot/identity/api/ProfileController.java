package com.playslot.identity.api;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.playslot.identity.application.port.in.ManageAccountProfile;
import com.playslot.shared.api.ApiProblemException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ProfileController {

    private final ManageAccountProfile profiles;

    ProfileController(ManageAccountProfile profiles) {
        this.profiles = profiles;
    }

    @PatchMapping(path = "/api/v1/me", consumes = "application/json")
    ResponseEntity<Void> update(Authentication actor, @Valid @RequestBody ProfileUpdate input) {
        if (!profiles.rename(UUID.fromString(actor.getName()), input.displayName())) {
            throw new ApiProblemException(HttpStatus.FORBIDDEN, "FORBIDDEN", "The request is not permitted.");
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(path = "/api/v1/me/password", consumes = "application/json")
    ResponseEntity<Void> changePassword(Authentication actor, @Valid @RequestBody PasswordUpdate input) {
        if (!profiles.changePassword(UUID.fromString(actor.getName()), input.currentPassword(), input.newPassword())) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "PASSWORD_CHANGE_REJECTED",
                "The password change could not be completed.");
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    record ProfileUpdate(@NotBlank @Size(max = 80) @Pattern(regexp = "[^\\p{Cc}\\p{Cs}]+") String displayName) {
        ProfileUpdate {
            displayName = displayName == null ? null : displayName.strip();
        }

        @JsonAnySetter
        public void rejectUnknown(String field, Object value) {
            throw new IllegalArgumentException("Unexpected profile field.");
        }
    }

    record PasswordUpdate(@NotBlank @Size(max = 256) String currentPassword,
                          @NotBlank @Pattern(regexp = AccountRecoveryController.PASSWORD_PATTERN) String newPassword) {
        @JsonAnySetter
        public void rejectUnknown(String field, Object value) {
            throw new IllegalArgumentException("Unexpected password field.");
        }

        @Override
        public String toString() {
            return "PasswordUpdate[redacted]";
        }
    }
}
