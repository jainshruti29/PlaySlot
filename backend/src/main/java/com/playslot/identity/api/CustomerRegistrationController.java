package com.playslot.identity.api;

import com.playslot.identity.application.port.in.RegisterCustomer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CustomerRegistrationController {

    private final RegisterCustomer registration;

    CustomerRegistrationController(RegisterCustomer registration) {
        this.registration = registration;
    }

    @PostMapping(path = "/api/v1/auth/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> register(@Valid @RequestBody RegistrationRequest request) {
        registration.register(request.email(), request.password());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
    }

    record RegistrationRequest(
        @NotBlank @Email @Size(max = 254) @Pattern(regexp = "[!-?A-~]+@[!-?A-~]+") String email,
        @NotBlank @Pattern(regexp = AccountRecoveryController.PASSWORD_PATTERN) String password
    ) {
        RegistrationRequest {
            email = email == null ? null : email.strip();
        }

        @Override
        public String toString() {
            return "RegistrationRequest[redacted]";
        }
    }

}
