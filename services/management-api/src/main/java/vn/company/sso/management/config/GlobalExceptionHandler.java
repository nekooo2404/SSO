package vn.company.sso.management.config;

import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.exception.StepUpRequiredException;
import vn.company.sso.management.keycloak.KeycloakOperationException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(StepUpRequiredException.class)
    public ResponseEntity<Map<String, Object>> handleStepUpRequired(StepUpRequiredException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "STEP_UP_REQUIRED");
        body.put("maxAge", ex.getMaxAge());
        if (ex.getRequiredAcr() != null) {
            body.put("requiredAcr", ex.getRequiredAcr());
        }
        if (ex.getCurrentAcr() != null) {
            body.put("currentAcr", ex.getCurrentAcr());
        }
        if (ex.getReason() != null) {
            body.put("reason", ex.getReason());
        }
        if (ex.getOperation() != null) {
            body.put("operation", ex.getOperation().name());
        }

        StringBuilder wwwAuth = new StringBuilder(
                "Bearer error=\"insufficient_user_authentication\", error_description=\"Step-up MFA required\""
        );
        if (ex.getRequiredAcr() != null && !ex.getRequiredAcr().isBlank()) {
            wwwAuth.append(", acr_values=\"").append(ex.getRequiredAcr().replace("\"", "")).append("\"");
        }
        wwwAuth.append(", max_age=\"").append(ex.getMaxAge()).append("\"");

        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .header(HttpHeaders.WWW_AUTHENTICATE, wwwAuth.toString())
                .body(body);
    }

    @ExceptionHandler({ForbiddenException.class, AccessDeniedException.class})
    public ResponseEntity<Map<String, Object>> handleForbidden(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("error", "FORBIDDEN", "message", safeMessage(ex)));
    }

    @ExceptionHandler({ConflictException.class, OptimisticLockingFailureException.class})
    public ResponseEntity<Map<String, Object>> handleConflict(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error", "CONFLICT", "message", safeMessage(ex)));
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(NotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("error", "NOT_FOUND", "message", safeMessage(ex)));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "BAD_REQUEST", "message", message.isBlank() ? "Validation failed" : message));
    }

    @ExceptionHandler({ConstraintViolationException.class, IllegalArgumentException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "BAD_REQUEST", "message", safeMessage(ex)));
    }

    @ExceptionHandler(UnsupportedOperationException.class)
    public ResponseEntity<Map<String, Object>> handleUnsupported(UnsupportedOperationException ex) {
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED)
                .body(Map.of("error", "NOT_IMPLEMENTED", "message", safeMessage(ex)));
    }

    @ExceptionHandler(KeycloakOperationException.class)
    public ResponseEntity<Map<String, Object>> handleKeycloakError(KeycloakOperationException ex) {
        HttpStatus status = ex.isRetryable() ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
        return ResponseEntity.status(status)
                .body(Map.of("error", "KEYCLOAK_ERROR", "message", safeMessage(ex)));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<Map<String, Object>> handleDatabaseUnavailable(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "DATABASE_UNAVAILABLE", "message", "Database temporarily unavailable"));
    }

    private String safeMessage(Exception ex) {
        return ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
    }
}
