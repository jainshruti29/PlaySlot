package com.playslot.identity.api;

import com.playslot.identity.application.port.in.RegisterCustomer;
import com.playslot.shared.api.ApiProblemException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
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
    ResponseEntity<RegistrationResponse> register(@Valid @RequestBody RegistrationRequest request) {
        if (!registration.register(request.email(), request.password())) {
            throw new ApiProblemException(HttpStatus.CONFLICT, "ACCOUNT_EXISTS",
                "An account already exists for this email address.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(new RegistrationResponse("REGISTERED"));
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

    record RegistrationResponse(String status) {}
}
