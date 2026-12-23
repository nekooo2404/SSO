package vn.company.sso.crm.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.company.sso.crm.observability.CrmSsoMetrics;
import vn.company.sso.crm.service.CrmSessionRevocationService;
import vn.company.sso.sdk.jwt.JwtValidationException;
import vn.company.sso.sdk.jwt.OfflineJwtValidator;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class CrmBearerAuthFilter extends OncePerRequestFilter {

    public static final String VERIFIED_PRINCIPAL_ATTR = "crm.verifiedPrincipal";

    private final OfflineJwtValidator jwtValidator;
    private final CrmSessionRevocationService sessionRevocationService;
    private final ObjectMapper objectMapper;
    private final CrmSsoMetrics crmSsoMetrics;

    @Autowired
    public CrmBearerAuthFilter(
            OfflineJwtValidator jwtValidator,
            CrmSessionRevocationService sessionRevocationService,
            ObjectMapper objectMapper,
            ObjectProvider<CrmSsoMetrics> crmSsoMetricsProvider
    ) {
        this(
                jwtValidator,
                sessionRevocationService,
                objectMapper,
                crmSsoMetricsProvider != null ? crmSsoMetricsProvider.getIfAvailable() : null
        );
    }

    public CrmBearerAuthFilter(
            OfflineJwtValidator jwtValidator,
            CrmSessionRevocationService sessionRevocationService,
            ObjectMapper objectMapper
    ) {
        this(jwtValidator, sessionRevocationService, objectMapper, (CrmSsoMetrics) null);
    }

    public CrmBearerAuthFilter(
            OfflineJwtValidator jwtValidator,
            CrmSessionRevocationService sessionRevocationService,
            ObjectMapper objectMapper,
            CrmSsoMetrics crmSsoMetrics
    ) {
        this.jwtValidator = jwtValidator;
        this.sessionRevocationService = sessionRevocationService;
        this.objectMapper = objectMapper;
        this.crmSsoMetrics = crmSsoMetrics;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null) {
            return true;
        }
        if (path.startsWith("/actuator/")
                || "/api/sso/backchannel-logout".equals(path)
                || path.startsWith("/api/dev/")) {
            return true;
        }
        return !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");
        try {
            VerifiedPrincipal principal = jwtValidator.validateAccessToken(authHeader);
            if (sessionRevocationService.isSessionRevoked(principal)) {
                recordJwtRejected("SESSION_REVOKED");
                writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
                        "SESSION_REVOKED", "Session has been revoked");
                return;
            }
            request.setAttribute(VERIFIED_PRINCIPAL_ATTR, principal);
            filterChain.doFilter(request, response);
        } catch (JwtValidationException ex) {
            recordJwtRejected(ex.getErrorCode());
            writeError(response, ex.getHttpStatus(), ex.getErrorCode(), ex.getMessage());
        } catch (DataAccessException | TransactionException ex) {
            recordJwtRejected("SESSION_STORE_UNAVAILABLE");
            writeError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "SESSION_STORE_UNAVAILABLE", "Local session revocation store is unavailable");
        }
    }

    private void recordJwtRejected(String reason) {
        if (crmSsoMetrics != null) {
            crmSsoMetrics.recordJwtRejected(reason);
        }
    }

    private void writeError(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status);
        body.put("error", code);
        body.put("message", message);
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
