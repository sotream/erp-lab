package lab.erp.contract.web;

import java.util.List;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/** Problem+json with a per-field list. Messages name fields, never submitted or stored values. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ApiExceptionHandler {

    @ExceptionHandler(BindException.class)
    ProblemDetail invalid(BindException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, e.getFieldErrors().stream()
                .map(f -> error(f.getField(), f.getDefaultMessage()))
                .toList());
    }

    /** A query parameter that breaks a constraint, such as size=500. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ProblemDetail invalid(HandlerMethodValidationException e) {
        return problem(HttpStatus.BAD_REQUEST, e.getParameterValidationResults().stream()
                .flatMap(r -> r.getResolvableErrors().stream()
                        .map(m -> error(r.getMethodParameter().getParameterName(), m.getDefaultMessage())))
                .toList());
    }

    @ExceptionHandler(FieldErrorsException.class)
    ProblemDetail invalid(FieldErrorsException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT,
                e.errors().entrySet().stream().map(x -> error(x.getKey(), x.getValue())).toList());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail invalid(MethodArgumentTypeMismatchException e) {
        return problem(HttpStatus.BAD_REQUEST, List.of(error(e.getName(), "invalid value")));
    }

    /** Unknown field or a wrong type or format: 422 naming the field. Malformed JSON: 400. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadable(HttpMessageNotReadableException e) {
        if (e.getCause() instanceof UnrecognizedPropertyException u) {
            return problem(HttpStatus.UNPROCESSABLE_CONTENT, List.of(error(u.getPropertyName(),
                    "is not a known field; known fields: " + u.getKnownPropertyIds().stream()
                            .map(String::valueOf).sorted().collect(java.util.stream.Collectors.joining(", ")))));
        }
        if (e.getCause() instanceof DatabindException d && !d.getPath().isEmpty()
                && d.getPath().getLast().getPropertyName() != null) {
            return problem(HttpStatus.UNPROCESSABLE_CONTENT, List.of(error(d.getPath().getLast().getPropertyName(), "invalid value")));
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Malformed request body");
    }

    /** Last resort: fixed detail, class name only in the log (messages can carry Postgres row details). */
    @ExceptionHandler(Exception.class)
    org.springframework.http.ResponseEntity<ProblemDetail> unexpected(Exception e) throws Exception {
        if (e instanceof org.springframework.security.access.AccessDeniedException
                || e instanceof org.springframework.security.core.AuthenticationException) {
            throw e;
        }
        if (e instanceof org.springframework.web.ErrorResponse r) {
            return org.springframework.http.ResponseEntity.status(r.getStatusCode()).body(r.getBody());
        }
        org.slf4j.LoggerFactory.getLogger(ApiExceptionHandler.class)
                .error("Unexpected error: {}", e.getClass().getName());
        return org.springframework.http.ResponseEntity.internalServerError().body(
                ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error"));
    }

    private static Map<String, String> error(String field, String message) {
        return Map.of("field", String.valueOf(field), "message", String.valueOf(message));
    }

    private static ProblemDetail problem(HttpStatus status, List<Map<String, String>> errors) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, "Invalid request");
        p.setProperty("errors", errors);
        return p;
    }
}
