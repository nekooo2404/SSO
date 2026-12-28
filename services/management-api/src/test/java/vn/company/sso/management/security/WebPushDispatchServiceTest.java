package vn.company.sso.management.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.bouncycastle.jce.ECNamedCurveTable;
import org.bouncycastle.jce.interfaces.ECPrivateKey;
import org.bouncycastle.jce.interfaces.ECPublicKey;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.jce.spec.ECNamedCurveParameterSpec;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Security;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

class WebPushDispatchServiceTest {

    @Test
    void initializesRealVapidP256KeypairWithBouncyCastle() throws Exception {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        ECNamedCurveParameterSpec spec = ECNamedCurveTable.getParameterSpec("prime256v1");
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("ECDH", BouncyCastleProvider.PROVIDER_NAME);
        kpg.initialize(spec);
        KeyPair keyPair = kpg.generateKeyPair();

        byte[] pubBytes = ((ECPublicKey) keyPair.getPublic()).getQ().getEncoded(false);
        byte[] privRaw = ((ECPrivateKey) keyPair.getPrivate()).getD().toByteArray();
        byte[] priv32 = new byte[32];
        int copyLen = Math.min(privRaw.length, 32);
        System.arraycopy(privRaw, privRaw.length - copyLen, priv32, 32 - copyLen, copyLen);

        String vapidPublic = Base64.getUrlEncoder().withoutPadding().encodeToString(pubBytes);
        String vapidPrivate = Base64.getUrlEncoder().withoutPadding().encodeToString(priv32);

        WebPushSubscriptionRepository repo = Mockito.mock(WebPushSubscriptionRepository.class);
        WebPushDispatchService service = new WebPushDispatchService(
                repo,
                new ObjectMapper(),
                vapidPublic,
                vapidPrivate,
                "mailto:security@qtsgroup.vn"
        );

        assertTrue(service.isConfigured());
        assertEquals(vapidPublic, service.getVapidPublicKey());

        // With no subscriptions returns NO_SUBSCRIPTIONS cleanly
        when(repo.findByUserIssuerAndUserSubject("iss", "sub-empty")).thenReturn(List.of());
        WebPushDispatchService.PushDispatchSummary emptyRes = service.sendToUser(
                "iss", "sub-empty", "Test", "Body", "/#/security", "tag");
        assertEquals(0, emptyRes.attempted());
        assertEquals("NO_SUBSCRIPTIONS", emptyRes.error());

        // Anti-SSRF validation: valid RFC 8030 push providers pass; internal/private/malformed endpoints fail closed
        WebPushDispatchService.validatePushEndpoint("https://fcm.googleapis.com/fcm/send/demo-123");
        WebPushDispatchService.validatePushEndpoint("https://wns2-sg2p.notify.windows.com/w/?token=abc");
        WebPushDispatchService.validatePushEndpoint("https://updates.push.services.mozilla.com/wpush/v2/abc");
        WebPushDispatchService.validatePushEndpoint("https://web.push.apple.com/Q123");

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> WebPushDispatchService.validatePushEndpoint("http://127.0.0.1:1/push-test"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> WebPushDispatchService.validatePushEndpoint("https://10.0.0.1/internal"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> WebPushDispatchService.validatePushEndpoint("https://sso-vault:8200/v1/sys/health"));

        // Defense-in-depth: even if a poisoned DB row points to 127.0.0.1, sendToUser refuses outbound HTTP call
        WebPushSubscriptionEntity poisoned = new WebPushSubscriptionEntity(
                UUID.randomUUID(), "iss", "sub-ssrf", null, "https://127.0.0.1/poisoned",
                vapidPublic, Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[16]),
                "TestAgent", Instant.now(), null
        );
        when(repo.findByUserIssuerAndUserSubject("iss", "sub-ssrf")).thenReturn(List.of(poisoned));
        WebPushDispatchService.PushDispatchSummary ssrfBlocked = service.sendToUser(
                "iss", "sub-ssrf", "Test", "Body", "/#/security", "tag");
        assertEquals(1, ssrfBlocked.attempted());
        assertEquals(0, ssrfBlocked.delivered());
        assertTrue(ssrfBlocked.vapidConfigured());
        assertNotEquals("VAPID_KEYS_NOT_CONFIGURED", ssrfBlocked.error());
        assertTrue(ssrfBlocked.error() != null && ssrfBlocked.error().contains("IllegalArgumentException"));
    }
}
