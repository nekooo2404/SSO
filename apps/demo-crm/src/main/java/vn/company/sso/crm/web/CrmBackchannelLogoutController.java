package vn.company.sso.crm.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.crm.observability.CrmSsoMetrics;
import vn.company.sso.crm.service.CrmOfflineSimulator;
import vn.company.sso.crm.service.CrmSessionRevocationService;
import vn.company.sso.sdk.jwt.JwtValidationException;
import vn.company.sso.sdk.lifecycle.BackchannelLogoutClaims;
import vn.company.sso.sdk.lifecycle.BackchannelLogoutVerifier;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/sso")
public class CrmBackchannelLogoutController {

    private final BackchannelLogoutVerifier logoutVerifier;
    private final CrmSessionRevocationService sessionRevocationService;
    private final CrmOfflineSimulator offlineSimulator;
    private final ObjectMapper objectMapper;
    private final CrmSsoMetrics crmSsoMetrics;

    @Autowired
    public CrmBackchannelLogoutController(
            BackchannelLogoutVerifier logoutVerifier,
            CrmSessionRevocationService sessionRevocationService,
            CrmOfflineSimulator offlineSimulator,
            ObjectMapper objectMapper,
            ObjectProvider<CrmSsoMetrics> crmSsoMetricsProvider
    ) {
        this(
                logoutVerifier,
                sessionRevocationService,
                offlineSimulator,
                objectMapper,
                crmSsoMetricsProvider != null ? crmSsoMetricsProvider.getIfAvailable() : null
        );
    }

    public CrmBackchannelLogoutController(
            BackchannelLogoutVerifier logoutVerifier,
            CrmSessionRevocationService sessionRevocationService,
            CrmOfflineSimulator offlineSimulator,
            ObjectMapper objectMapper
    ) {
        this(logoutVerifier, sessionRevocationService, offlineSimulator, objectMapper, (CrmSsoMetrics) null);
    }

    public CrmBackchannelLogoutController(
            BackchannelLogoutVerifier logoutVerifier,
            CrmSessionRevocationService sessionRevocationService,
            CrmOfflineSimulator offlineSimulator,
            ObjectMapper objectMapper,
            CrmSsoMetrics crmSsoMetrics
    ) {
        this.logoutVerifier = logoutVerifier;
        this.sessionRevocationService = sessionRevocationService;
        this.offlineSimulator = offlineSimulator;
        this.objectMapper = objectMapper;
        this.crmSsoMetrics = crmSsoMetrics;
    }

    @PostMapping(
            value = "/backchannel-logout",
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.APPLICATION_JSON_VALUE, MediaType.ALL_VALUE}
    )
    public ResponseEntity<Map<String, Object>> backchannelLogout(HttpServletRequest request) throws IOException {
        if (offlineSimulator.isOffline()) {
            recordBclOutcome("offline");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(Map.of(
                            "timestamp", Instant.now().toString(),
                            "status", 503,
                            "error", "APP_SIMULATED_OFFLINE",
                            "message", "demo-crm is currently simulated offline"
                    ));
        }

        String logoutToken = extractLogoutToken(request);
        try {
            BackchannelLogoutClaims claims = logoutVerifier.verify(logoutToken);
            sessionRevocationService.revokeFromLogout(claims);
            recordBclOutcome("accepted");

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "LOGGED_OUT");
            body.put("issuer", claims.issuer());
            body.put("subject", claims.subject());
            body.put("sid", claims.sessionId());
            body.put("jti", claims.jti());
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(body);
        } catch (JwtValidationException ex) {
            recordBclOutcome("rejected");
            return ResponseEntity.status(ex.getHttpStatus())
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(Map.of(
                            "timestamp", Instant.now().toString(),
                            "status", ex.getHttpStatus(),
                            "error", ex.getErrorCode(),
                            "message", ex.getMessage()
                    ));
        }
    }

    private void recordBclOutcome(String outcome) {
        if (crmSsoMetrics != null) {
            crmSsoMetrics.recordBclReceived(outcome);
        }
    }

    private String extractLogoutToken(HttpServletRequest request) throws IOException {
        String param = request.getParameter("logout_token");
        if (param != null && !param.isBlank()) {
            return param.trim();
        }

        byte[] rawBytes = request.getInputStream().readAllBytes();
        if (rawBytes.length == 0) {
            return null;
        }
        String rawBody = new String(rawBytes, StandardCharsets.UTF_8).trim();
        if (rawBody.isEmpty()) {
            return null;
        }

        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase().contains(MediaType.APPLICATION_JSON_VALUE)
                || rawBody.startsWith("{")) {
            try {
                JsonNode node = objectMapper.readTree(rawBody);
                JsonNode tokenNode = node.path("logout_token");
                if (!tokenNode.isMissingNode() && !tokenNode.isNull()) {
                    return tokenNode.asText();
                }
            } catch (Exception ignored) {
                return null;
            }
            return null;
        }

        // Fallback form-urlencoded parsing when servlet container didn't populate parameter map
        for (String pair : rawBody.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                if ("logout_token".equals(key)) {
                    return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                }
            }
        }
        return null;
    }
}
