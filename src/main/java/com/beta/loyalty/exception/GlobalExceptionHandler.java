package com.beta.loyalty.exception;

import com.beta.loyalty.observability.RequestLoggingFilter;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    record ApiError(String error, int status, OffsetDateTime timestamp) {}
    // 500 only: carries the correlation id so a user/client can quote it and the matching log
    // lines (incl. the stack trace) can be found instantly.
    record ServerError(String error, int status, OffsetDateTime timestamp, String requestId) {}
    record ValidationError(String error, int status, OffsetDateTime timestamp, Map<String, String> fields) {}

    // 400 — invalid input (manual throws)
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiError badRequest(IllegalArgumentException ex) {
        return new ApiError(ex.getMessage(), 400, OffsetDateTime.now());
    }

    // 400 — body is not valid JSON or doesn't fit the DTO (e.g. a line break inside a string,
    // wrong type). The parser's message may echo request content, so it is not returned.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiError unreadableBody(HttpMessageNotReadableException ex) {
        return new ApiError("Malformed request body", 400, OffsetDateTime.now());
    }

    // 400 — required query param missing (?from=...) or not parseable (bad date, UUID, enum)
    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiError missingParam(MissingServletRequestParameterException ex) {
        return new ApiError("Missing request parameter: " + ex.getParameterName(), 400, OffsetDateTime.now());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiError badParam(MethodArgumentTypeMismatchException ex) {
        return new ApiError("Invalid value for parameter: " + ex.getName(), 400, OffsetDateTime.now());
    }

    // 400 — @Valid on @RequestBody failed
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ValidationError validationFailed(MethodArgumentNotValidException ex) {
        Map<String, String> fields = ex.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(
                        FieldError::getField,
                        fe -> fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "invalid",
                        (a, b) -> a
                ));
        return new ValidationError("Validation failed", 400, OffsetDateTime.now(), fields);
    }

    // 400 — @Validated on path/query params failed
    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiError constraintViolation(ConstraintViolationException ex) {
        return new ApiError(ex.getMessage(), 400, OffsetDateTime.now());
    }

    // 401 — unauthenticated
    @ExceptionHandler(UnauthorizedException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public ApiError unauthorized(UnauthorizedException ex) {
        return new ApiError(ex.getMessage(), 401, OffsetDateTime.now());
    }

    // 403 — authenticated but not permitted (e.g. staff not assigned to venue)
    @ExceptionHandler(ForbiddenException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ApiError forbidden(ForbiddenException ex) {
        return new ApiError(ex.getMessage(), 403, OffsetDateTime.now());
    }

    // 403 — role check failed (@PreAuthorize hasRole('STAFF')/hasRole('OWNER') denial).
    // Spring Security throws these instead of our own ForbiddenException, so without this
    // handler they'd fall through to the generic 500 below and mask a routine access denial
    // as a server error.
    @ExceptionHandler({AuthorizationDeniedException.class, AccessDeniedException.class})
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ApiError accessDenied(RuntimeException ex) {
        return new ApiError("Access denied", 403, OffsetDateTime.now());
    }

    // 429 — login lockout (the per-request rate limit answers 429 itself in RateLimitFilter,
    // before a controller is ever reached)
    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<ApiError> tooManyRequests(TooManyRequestsException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(new ApiError(ex.getMessage(), 429, OffsetDateTime.now()));
    }

    // 404 — resource not found
    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ApiError notFound(NotFoundException ex) {
        return new ApiError(ex.getMessage(), 404, OffsetDateTime.now());
    }

    // 404 — no endpoint for this path (e.g. a typo or trailing slash); not a server error
    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ApiError noEndpoint(NoResourceFoundException ex) {
        return new ApiError("Not found", 404, OffsetDateTime.now());
    }

    // 409 — business rule conflict (insufficient points, reward inactive, friendship blocked, etc.)
    @ExceptionHandler(ConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ApiError conflict(ConflictException ex) {
        return new ApiError(ex.getMessage(), 409, OffsetDateTime.now());
    }

    // 502 — an upstream service (e.g. fiscal receipt verification) failed; client may retry
    @ExceptionHandler(ExternalServiceException.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    public ApiError badGateway(ExternalServiceException ex) {
        return new ApiError(ex.getMessage(), 502, OffsetDateTime.now());
    }

    // 500 — unexpected error; log full trace internally, return generic message to client
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ServerError unexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return new ServerError("An unexpected error occurred", 500, OffsetDateTime.now(),
                MDC.get(RequestLoggingFilter.MDC_REQUEST_ID));
    }
}
