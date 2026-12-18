package com.playslot.identity.api;

import java.util.Optional;
import java.util.UUID;

import com.playslot.identity.application.port.in.AdmitPasswordRequest;
import com.playslot.identity.application.port.in.AuthenticateAccount;
import com.playslot.identity.application.port.in.ManageAccountProfile;
import com.playslot.shared.api.ApiProblemException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class AuthenticationController {

    private final AuthenticateAccount authentication;
    private final ManageAccountProfile profiles;
    private final AdmitPasswordRequest admission;

    AuthenticationController(AuthenticateAccount authentication, ManageAccountProfile profiles,
                             AdmitPasswordRequest admission) {
        this.authentication = authentication;
        this.profiles = profiles;
        this.admission = admission;
    }

    @PostMapping(path = "/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest transport) {
        if (!admission.allowLogin(request.email(), transport.getRemoteAddr())) {
            throw new ApiProblemException(HttpStatus.TOO_MANY_REQUESTS, "AUTH_REQUEST_LIMIT",
                "Too many authentication requests. Try again later.");
        }
        return tokenResponse(authentication.login(request.email(), request.password()));
    }

    @PostMapping(path = "/auth/refresh", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TokenResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        return tokenResponse(authentication.refresh(request.refreshToken()));
    }

    @PostMapping(path = "/auth/logout", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest request) {
        authentication.logout(request.refreshToken());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/me")
    ResponseEntity<ManageAccountProfile.View> me(Authentication principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(profiles.read(UUID.fromString(principal.getName())));
    }

    private static ResponseEntity<TokenResponse> tokenResponse(Optional<AuthenticateAccount.Tokens> result) {
        var tokens = result.orElseThrow(() -> new ApiProblemException(HttpStatus.UNAUTHORIZED,
            "INVALID_CREDENTIALS", "The credentials are invalid."));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new TokenResponse(tokens.accessToken(), tokens.refreshToken(), "Bearer", tokens.expiresIn()));
    }

    record LoginRequest(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 256) String password) {
        LoginRequest {
            email = email == null ? null : email.strip();
        }

        @Override public String toString() { return "LoginRequest[redacted]"; }
    }

    record RefreshRequest(@NotBlank @Size(max = 2048) String refreshToken) {
        @Override public String toString() { return "RefreshRequest[redacted]"; }
    }

    record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {
        @Override public String toString() { return "TokenResponse[redacted]"; }
    }

}
