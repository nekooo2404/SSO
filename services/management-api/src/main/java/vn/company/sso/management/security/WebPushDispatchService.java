package vn.company.sso.management.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.apache.http.HttpResponse;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.Security;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * RFC 8291 (aes128gcm) + RFC 8292 (VAPID) Web Push Dispatcher for QTS SSO.
 * Automatically prunes expired 404/410 push endpoints from PostgreSQL.
 */
@Service
public class WebPushDispatchService {

    private static final Logger log = LoggerFactory.getLogger(WebPushDispatchService.class);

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
                Notification notification = new Notification(
                        sub.getEndpoint(),
                        sub.getP256dh(),
                        sub.getAuthSecret(),
                        payloadJson
                );
                HttpResponse response = pushService.send(notification);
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
            } catch (Exception ex) {
                lastError = ex.getClass().getSimpleName() + ": " + ex.getMessage();
                log.warn("Web Push dispatch failed for subject={}: {}", subject, ex.getMessage());
            }
        }

        return new PushDispatchSummary(subs.size(), delivered, pruned, true, lastStatus, lastError);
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
