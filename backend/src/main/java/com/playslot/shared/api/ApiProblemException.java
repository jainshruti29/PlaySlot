package com.playslot.shared.api;

import org.springframework.http.HttpStatus;

/** An HTTP adapter's explicit mapping of a known failure to a public response. */
public final class ApiProblemException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final String publicDetail;

    public ApiProblemException(HttpStatus status, String code, String publicDetail) {
        super(code);
        this.status = status;
        this.code = code;
        this.publicDetail = publicDetail;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public String publicDetail() {
        return publicDetail;
    }
}
