package vn.company.sso.management.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.config.SecurityProperties;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public class HrmHmacFilter extends OncePerRequestFilter {

    public static final String SIGNATURE_HEADER = "X-HRM-Signature";
    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private final HrmHmacVerifier hmacVerifier;
    private final SecurityProperties securityProperties;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public HrmHmacFilter(
            HrmHmacVerifier hmacVerifier,
            SecurityProperties securityProperties,
            AuditService auditService,
            ObjectMapper objectMapper
    ) {
        this.hmacVerifier = hmacVerifier;
        this.securityProperties = securityProperties;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String actorIss = null;
        String actorSub = null;
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            actorIss = jwt.getIssuer() != null ? jwt.getIssuer().toString() : jwt.getClaimAsString("iss");
            actorSub = jwt.getSubject();

            String expectedIss = securityProperties.getPlatformIssuer();
            if (expectedIss != null && !expectedIss.isBlank() && !expectedIss.equals(actorIss)) {
                auditDenied(actorIss, actorSub, null, "hrm_invalid_issuer");
                writeError(response, HttpServletResponse.SC_FORBIDDEN, "FORBIDDEN", "Invalid HRM token issuer");
                return;
            }
            String expectedAud = securityProperties.getHrmAudience();
            List<String> audiences = jwt.getAudience();
            if (expectedAud != null && !expectedAud.isBlank()
                    && (audiences == null || !audiences.contains(expectedAud))) {
                auditDenied(actorIss, actorSub, null, "hrm_invalid_audience");
                writeError(response, HttpServletResponse.SC_FORBIDDEN, "FORBIDDEN", "Invalid HRM token audience");
                return;
            }
        }

        String idempotencyKey = request.getHeader(IDEMPOTENCY_KEY_HEADER);
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            auditDenied(actorIss, actorSub, null, "missing_idempotency_key");
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "BAD_REQUEST", "Missing Idempotency-Key header");
            return;
        }
        if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH || containsControlChars(idempotencyKey)) {
            auditDenied(actorIss, actorSub, sanitizeForAudit(idempotencyKey), "invalid_idempotency_key");
            writeError(
                    response,
                    HttpServletResponse.SC_BAD_REQUEST,
                    "BAD_REQUEST",
                    "Invalid Idempotency-Key header: must be <= 128 characters with no control characters"
            );
            return;
        }

        String signature = request.getHeader(SIGNATURE_HEADER);
        if (signature == null || signature.isBlank()) {
            auditDenied(actorIss, actorSub, idempotencyKey, "missing_hrm_signature");
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "INVALID_SIGNATURE", "Missing X-HRM-Signature header");
            return;
        }

        CachedBodyHttpServletRequest wrappedRequest;
        try {
            wrappedRequest = new CachedBodyHttpServletRequest(request);
        } catch (CachedBodyHttpServletRequest.PayloadTooLargeException ex) {
            auditDenied(actorIss, actorSub, idempotencyKey, "payload_too_large");
            writeError(
                    response,
                    HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE,
                    "PAYLOAD_TOO_LARGE",
                    "Request body exceeds maximum allowed size of " + ex.getMaxBytes() + " bytes"
            );
            return;
        }
        if (!hmacVerifier.verify(wrappedRequest.getCachedBody(), signature)) {
            auditDenied(actorIss, actorSub, idempotencyKey, "invalid_hrm_signature");
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "INVALID_SIGNATURE", "Invalid HRM HMAC signature");
            return;
        }

        filterChain.doFilter(wrappedRequest, response);
    }

    private boolean containsControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private String sanitizeForAudit(String value) {
        StringBuilder sb = new StringBuilder(Math.min(value.length(), MAX_IDEMPOTENCY_KEY_LENGTH));
        for (int i = 0; i < value.length() && sb.length() < MAX_IDEMPOTENCY_KEY_LENGTH; i++) {
            char c = value.charAt(i);
            if (!Character.isISOControl(c)) {
                sb.append(c);
            }
        }
        String cleaned = sb.toString().trim();
        return cleaned.isEmpty() ? null : cleaned;
    }

    private void auditDenied(String actorIss, String actorSub, String operationId, String reason) {
        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                operationId,
                actorIss,
                actorSub,
                null,
                "HRM_SYNC_AUTH",
                "HRM_ENDPOINT",
                operationId,
                "DENIED",
                "{\"reason\":\"" + reason + "\"}"
        ));
    }

    private void writeError(HttpServletResponse response, int status, String error, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), Map.of("error", error, "message", message));
    }
}
