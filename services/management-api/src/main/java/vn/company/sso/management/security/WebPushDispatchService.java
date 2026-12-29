package vn.company.sso.management.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.apache.http.HttpResponse;
import org.apache.http.util.EntityUtils;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.security.Security;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * RFC 8291 (aes128gcm) + RFC 8292 (VAPID) Web Push Dispatcher for QTS SSO.
 * Enforces strict Web Push provider allowlist (Anti-SSRF) and automatically
 * prunes expired 404/410 push endpoints from PostgreSQL.
 */
@Service
public class WebPushDispatchService {

    private static final Logger log = LoggerFactory.getLogger(WebPushDispatchService.class);

    private static final Set<String> ALLOWED_EXACT_HOSTS = Set.of(
            "fcm.googleapis.com",
            "updates.push.services.mozilla.com",
            "web.push.apple.com"
    );

    private static final List<String> ALLOWED_HOST_SUFFIXES = List.of(
            ".push.services.mozilla.com",
            ".notify.windows.com",
            ".push.apple.com",
            ".push.samsungosp.com"
    );

    /**
     * Strict Anti-SSRF validation for Web Push subscription endpoints.
     * Only HTTPS on default port (443) to recognized RFC 8030 browser push services is allowed.
     */
    public static void validatePushEndpoint(String rawEndpoint) {
        if (!StringUtils.hasText(rawEndpoint)) {
            throw new IllegalArgumentException("Push endpoint must not be blank");
        }
        String trimmed = rawEndpoint.trim();
        if (trimmed.length() > 1024) {
            throw new IllegalArgumentException("Push endpoint exceeds maximum length");
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Push endpoint is not a valid URI");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("Push endpoint must use https://");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("Push endpoint must not include userinfo credentials");
        }
        if (uri.getPort() != -1 && uri.getPort() != 443) {
            throw new IllegalArgumentException("Push endpoint must use standard HTTPS port 443");
        }
        String host = uri.getHost();
        if (!StringUtils.hasText(host)) {
            throw new IllegalArgumentException("Push endpoint must include a valid host");
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        while (normalizedHost.endsWith(".")) {
            normalizedHost = normalizedHost.substring(0, normalizedHost.length() - 1);
        }
        boolean allowed = ALLOWED_EXACT_HOSTS.contains(normalizedHost);
        if (!allowed) {
            for (String suffix : ALLOWED_HOST_SUFFIXES) {
                if (normalizedHost.endsWith(suffix) && normalizedHost.length() > suffix.length()) {
                    allowed = true;
                    break;
                }
            }
        }
        if (!allowed) {
            throw new IllegalArgumentException("Push endpoint host is not a recognized Web Push service provider: " + normalizedHost);
        }
    }

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    private final WebPushSubscriptionRepository subscriptionRepository;
    private final ObjectMapper objectMapper;
    private final String vapidPublicKey;
    private final String vapidPrivateKey;
    private final String vapidSubject;
    private volatile PushService cachedPushService;

    public WebPushDispatchService(
            WebPushSubscriptionRepository subscriptionRepository,
            ObjectMapper objectMapper,
            @Value("${QTS_VAPID_PUBLIC_KEY:}") String vapidPublicKey,
            @Value("${QTS_VAPID_PRIVATE_KEY:}") String vapidPrivateKey,
            @Value("${QTS_VAPID_SUBJECT:mailto:security@qtsgroup.vn}") String vapidSubject
    ) {
        this.subscriptionRepository = Objects.requireNonNull(subscriptionRepository);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.vapidPublicKey = vapidPublicKey != null ? vapidPublicKey.trim() : "";
        this.vapidPrivateKey = vapidPrivateKey != null ? vapidPrivateKey.trim() : "";
        this.vapidSubject = StringUtils.hasText(vapidSubject) ? vapidSubject.trim() : "mailto:security@qtsgroup.vn";
    }

    public boolean isConfigured() {
        return StringUtils.hasText(vapidPublicKey) && StringUtils.hasText(vapidPrivateKey);
    }

    public String getVapidPublicKey() {
        return StringUtils.hasText(vapidPublicKey) ? vapidPublicKey : null;
    }

    public PushDispatchSummary sendToUser(
            String issuer,
            String subject,
            String title,
            String body,
            String url,
            String tag
    ) {
        List<WebPushSubscriptionEntity> subs =
                subscriptionRepository.findByUserIssuerAndUserSubject(issuer, subject);
        if (subs.isEmpty()) {
            return new PushDispatchSummary(0, 0, 0, isConfigured(), 0, "NO_SUBSCRIPTIONS");
        }
        if (!isConfigured()) {
            return new PushDispatchSummary(subs.size(), 0, 0, false, 0, "VAPID_KEYS_NOT_CONFIGURED");
        }

        PushService pushService;
        try {
            pushService = resolvePushService();
        } catch (Exception ex) {
            log.warn("Failed to initialize VAPID PushService: {}", ex.getMessage());
            return new PushDispatchSummary(subs.size(), 0, 0, false, 0, "VAPID_INIT_FAILED: " + ex.getMessage());
        }

        String payloadJson;
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("title", title);
            payload.put("body", body);
            payload.put("url", StringUtils.hasText(url) ? url : "/#/security");
            payload.put("tag", StringUtils.hasText(tag) ? tag : "qts-sso-alert");
            payload.put("sentAt", Instant.now().toString());
            payloadJson = objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            return new PushDispatchSummary(subs.size(), 0, 0, true, 0, "SERIALIZATION_ERROR");
        }

        int delivered = 0;
        int pruned = 0;
        int lastStatus = 0;
        String lastError = null;
        Instant now = Instant.now();

        for (WebPushSubscriptionEntity sub : subs) {
            try {
                validatePushEndpoint(sub.getEndpoint());
                Notification notification = new Notification(
                        sub.getEndpoint(),
                        sub.getP256dh(),
                        sub.getAuthSecret(),
                        payloadJson
                );
                HttpResponse response = null;
                try {
                    response = pushService.send(notification);
                    int status = response.getStatusLine().getStatusCode();
                    lastStatus = status;
                    if (status >= 200 && status < 300) {
                        delivered++;
                        sub.setLastUsedAt(now);
                        subscriptionRepository.save(sub);
                    } else if (status == 404 || status == 410) {
                        pruned++;
                        subscriptionRepository.delete(sub);
                    } else {
                        lastError = "HTTP_" + status;
                        log.warn("Web Push endpoint returned HTTP {} for subject={}", status, subject);
                    }
                } finally {
                    if (response != null) {
                        EntityUtils.consumeQuietly(response.getEntity());
                    }
                }
            } catch (Exception ex) {
                lastError = sanitizeError(ex);
                log.warn("Web Push dispatch failed for subject={}: {}", subject, lastError);
            }
        }

        return new PushDispatchSummary(subs.size(), delivered, pruned, true, lastStatus, lastError);
    }

    static String sanitizeError(Exception ex) {
        String type = ex.getClass().getSimpleName();
        String msg = ex.getMessage();
        if (!StringUtils.hasText(msg)) {
            return type;
        }
        String cleaned = msg.replaceAll("[\\r\\n\\t\\p{Cntrl}]+", " ").trim();
        if (cleaned.length() > 120) {
            cleaned = cleaned.substring(0, 120) + "...";
        }
        return type + ": " + cleaned;
    }

    private PushService resolvePushService() throws Exception {
        PushService current = cachedPushService;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (cachedPushService == null) {
                cachedPushService = new PushService(vapidPublicKey, vapidPrivateKey, vapidSubject);
            }
            return cachedPushService;
        }
    }

    public record PushDispatchSummary(
            int attempted,
            int delivered,
            int pruned,
            boolean vapidConfigured,
            int lastHttpStatus,
            String error
    ) {
    }
}
