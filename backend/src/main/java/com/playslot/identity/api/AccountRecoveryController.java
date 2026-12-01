package com.playslot.identity.api;

import com.playslot.identity.application.port.in.AccountRecovery;
import com.playslot.identity.application.port.in.AccountRecovery.Purpose;
import com.playslot.shared.api.ApiProblemException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/auth", consumes = "application/json")
class AccountRecoveryController {

    static final String PASSWORD_PATTERN = "[^\\p{Cs}\\x00]{15,128}";
    private static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{43}";
    private final AccountRecovery recovery;

    AccountRecoveryController(AccountRecovery recovery) {
        this.recovery = recovery;
    }

    @PostMapping("/email-verification/request")
    ResponseEntity<Void> requestVerification(@Valid @RequestBody EmailRequest input, HttpServletRequest request) {
        return request(Purpose.VERIFY_EMAIL, input.email(), request);
    }

    @PostMapping("/password-reset/request")
    ResponseEntity<Void> requestReset(@Valid @RequestBody EmailRequest input, HttpServletRequest request) {
        return request(Purpose.RESET_PASSWORD, input.email(), request);
    }

    @PostMapping("/email-verification/confirm")
    ResponseEntity<Void> verify(@Valid @RequestBody Verification input, HttpServletRequest request) {
        return confirm(Purpose.VERIFY_EMAIL, input.token(), null, request);
    }

    @PostMapping("/password-reset/confirm")
    ResponseEntity<Void> reset(@Valid @RequestBody Reset input, HttpServletRequest request) {
        return confirm(Purpose.RESET_PASSWORD, input.token(), input.password(), request);
    }

    private ResponseEntity<Void> request(Purpose purpose, String email, HttpServletRequest request) {
        recovery.request(purpose, email, request.getRemoteAddr());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
    }

    private ResponseEntity<Void> confirm(Purpose purpose, String token, String password, HttpServletRequest request) {
        if (!recovery.confirm(purpose, token, password, request.getRemoteAddr())) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_CHALLENGE", "The code is invalid or expired.");
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    record EmailRequest(@NotBlank @Email @Size(max = 254) @Pattern(regexp = "[!-?A-~]+@[!-?A-~]+") String email) {
        EmailRequest { email = email == null ? null : email.strip(); }
        @Override public String toString() { return "EmailRequest[redacted]"; }
    }

    record Verification(@NotBlank @Pattern(regexp = TOKEN_PATTERN) String token) {
        @Override public String toString() { return "Verification[redacted]"; }
    }

    record Reset(@NotBlank @Pattern(regexp = TOKEN_PATTERN) String token,
                 @NotBlank @Pattern(regexp = PASSWORD_PATTERN) String password) {
        @Override public String toString() { return "Reset[redacted]"; }
    }
}
