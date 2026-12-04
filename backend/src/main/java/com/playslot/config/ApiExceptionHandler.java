package com.playslot.config;

import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.shared.api.ApiProblemException;
import com.playslot.venue.application.port.in.OwnerOnboarding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.Errors;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiProblemException.class)
    ResponseEntity<Object> handleApiProblem(ApiProblemException exception, WebRequest request) {
        return handleExceptionInternal(exception, null, HttpHeaders.EMPTY, exception.status(), request);
    }

    @ExceptionHandler(ReadBookings.Missing.class)
    ResponseEntity<Object> handleBookingMissing(WebRequest request) {
        return handleApiProblem(new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND",
            "The resource was not found."), request);
    }

    @ExceptionHandler(OwnerOnboarding.Rejected.class)
    ResponseEntity<Object> handleOnboarding(OwnerOnboarding.Rejected exception, WebRequest request) {
        ApiProblemException problem = switch (exception.failure()) {
            case FORBIDDEN -> new ApiProblemException(HttpStatus.FORBIDDEN, "FORBIDDEN", "The request is not permitted.");
            case MISSING -> new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The resource was not found.");
            case PARTNER_APPROVAL_REQUIRED -> new ApiProblemException(HttpStatus.FORBIDDEN, "PARTNER_APPROVAL_REQUIRED",
                "An approved partner application is required.");
            case STATE_CONFLICT -> new ApiProblemException(HttpStatus.CONFLICT, "VENUE_TRANSITION_INVALID",
                "The requested transition is unavailable in the current state.");
            case VERSION_CONFLICT -> new ApiProblemException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "The venue version has changed.");
            case IDEMPOTENCY_MISMATCH -> new ApiProblemException(HttpStatus.CONFLICT, "IDEMPOTENCY_MISMATCH",
                "The idempotency key was used for another request.");
            case INVALID_AMENITY -> new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Use active amenity codes.");
            case INVALID_SPORT -> new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_SPORT", "Use enabled sport IDs.");
            case COURTS_CHANGED -> new ApiProblemException(HttpStatus.CONFLICT, "VENUE_COURTS_CHANGED",
                "Court configuration changed. Retry the request.");
            case INVALID_MEDIA -> new ApiProblemException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "INVALID_MEDIA",
                "Supply a valid PNG or JPEG within the image dimension limit.");
            case MEDIA_SIZE -> new ApiProblemException(HttpStatus.PAYLOAD_TOO_LARGE, "MEDIA_SIZE", "The photo exceeds the size limit.");
            case MEDIA_LIMIT -> new ApiProblemException(HttpStatus.CONFLICT, "MEDIA_LIMIT", "The venue already has 12 photos.");
            case MEDIA_UNAVAILABLE -> new ApiProblemException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                "Photo storage is temporarily unavailable.");
            case INVALID_SCHEDULE -> new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE",
                "Supply valid, nonoverlapping schedule intervals and timezone settings.");
            case SCHEDULE_CONFLICT -> new ApiProblemException(HttpStatus.CONFLICT, "SCHEDULE_CONFLICT",
                "The change conflicts with the venue calendar or its timezone history.");
            case RESERVED_INVENTORY -> new ApiProblemException(HttpStatus.CONFLICT, "RESERVED_INVENTORY",
                "The calendar change would affect an active reservation.");
        };
        return handleApiProblem(problem, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception exception, WebRequest request) {
        return handleExceptionInternal(
            exception, null, HttpHeaders.EMPTY, HttpStatus.INTERNAL_SERVER_ERROR, request
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(AccessDeniedException exception, WebRequest request) {
        return handleExceptionInternal(exception, null, HttpHeaders.EMPTY, HttpStatus.FORBIDDEN, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
        Exception exception, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request
    ) {
        ProblemDetail detail;
        if (exception instanceof ApiProblemException known) {
            detail = problem(status, known.code(), known.publicDetail(), request);
        } else {
            detail = standardProblem(status, request);
            if (status.value() == 400) {
                List<Violation> violations = violations(exception)
                    .distinct()
                    .sorted(Comparator.comparing(Violation::field).thenComparing(Violation::rule))
                    .toList();
                if (!violations.isEmpty()) {
                    detail.setProperty("violations", violations);
                }
            }
            if (status.is5xxServerError()) {
                LOG.error("Unexpected request failure of type {}", exception.getClass().getName());
            }
        }

        HttpHeaders responseHeaders = new HttpHeaders();
        responseHeaders.addAll(headers);
        responseHeaders.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        return super.handleExceptionInternal(exception, detail, responseHeaders, status, request);
    }

    private static ProblemDetail standardProblem(HttpStatusCode status, WebRequest request) {
        return switch (status.value()) {
            case 400 -> problem(status, "VALIDATION_ERROR", "The request contains invalid or missing input.", request);
            case 401 -> problem(status, "INVALID_ACCESS_TOKEN", "A valid bearer access token is required.", request);
            case 403 -> problem(status, "FORBIDDEN", "The request is not permitted.", request);
            case 404 -> problem(status, "RESOURCE_NOT_FOUND", "The requested resource was not found.", request);
            case 405 -> problem(status, "METHOD_NOT_ALLOWED", "The HTTP method is not supported for this resource.", request);
            case 406 -> problem(status, "NOT_ACCEPTABLE", "The requested response media type is not supported.", request);
            case 415 -> problem(status, "UNSUPPORTED_MEDIA_TYPE", "The request media type is not supported.", request);
            case 503 -> problem(status, "DEPENDENCY_UNAVAILABLE", "The service is temporarily unavailable.", request);
            default -> status.is5xxServerError()
                ? problem(status, "INTERNAL_ERROR", "The server could not complete the request.", request)
                : problem(status, "REQUEST_REJECTED", "The request could not be accepted.", request);
        };
    }

    private static ProblemDetail problem(HttpStatusCode status, String code, String message, WebRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setProperty("code", code);
        Object traceId = request.getAttribute(CorrelationIdFilter.ATTRIBUTE, WebRequest.SCOPE_REQUEST);
        if (traceId instanceof String id) {
            detail.setProperty("traceId", id);
            detail.setInstance(URI.create("urn:uuid:" + id));
        }
        return detail;
    }

    private static Stream<Violation> violations(Exception exception) {
        return switch (exception) {
            case MethodArgumentNotValidException invalid -> bindingViolations(invalid.getBindingResult());
            case HandlerMethodValidationException invalid -> invalid.getParameterValidationResults().stream()
                .flatMap(ApiExceptionHandler::parameterViolations);
            case MethodArgumentTypeMismatchException mismatch -> Stream.of(new Violation(mismatch.getName(), "typeMismatch"));
            case MissingServletRequestParameterException missing -> Stream.of(new Violation(missing.getParameterName(), "Required"));
            case MissingRequestHeaderException missing -> Stream.of(new Violation(missing.getHeaderName(), "Required"));
            case TypeMismatchException mismatch -> Stream.of(new Violation("request", "typeMismatch"));
            default -> Stream.empty();
        };
    }

    private static Stream<Violation> bindingViolations(Errors errors) {
        return Stream.concat(
            errors.getFieldErrors().stream().map(error -> new Violation(
                error.getField().replaceAll("\\[[^\\]]*\\]", "[]"), Objects.requireNonNullElse(error.getCode(), "Invalid")
            )),
            errors.getGlobalErrors().stream().map(error ->
                new Violation("request", Objects.requireNonNullElse(error.getCode(), "Invalid")))
        );
    }

    private static Stream<Violation> parameterViolations(ParameterValidationResult result) {
        if (result instanceof ParameterErrors errors) {
            return bindingViolations(errors);
        }
        String field = requestParameterName(result.getMethodParameter());
        return result.getResolvableErrors().stream().map(error -> {
            String[] codes = error.getCodes();
            return new Violation(field, codes == null || codes.length == 0 ? "Invalid" : codes[codes.length - 1]);
        });
    }

    private static String requestParameterName(MethodParameter parameter) {
        RequestParam annotation = parameter.getParameterAnnotation(RequestParam.class);
        if (annotation != null) {
            if (!annotation.name().isEmpty()) return annotation.name();
            if (!annotation.value().isEmpty()) return annotation.value();
        }
        return Objects.requireNonNullElse(parameter.getParameterName(), "request");
    }

    private record Violation(String field, String rule) {}
}
