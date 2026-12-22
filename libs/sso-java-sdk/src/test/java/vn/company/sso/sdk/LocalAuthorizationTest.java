package vn.company.sso.sdk;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.company.sso.sdk.authz.GrantDecision;
import vn.company.sso.sdk.authz.GrantStoreUnavailableException;
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.authz.LocalGrantRecord;
import vn.company.sso.sdk.authz.LocalGrantSnapshot;
import vn.company.sso.sdk.authz.LocalGrantStore;
import vn.company.sso.sdk.authz.LocalUserRecord;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalAuthorizationTest {

    private static final String ISSUER = "https://login.sso.local/realms/cty-b";
    private static final String SUBJECT = "sub-nv-001";
    private static final String TENANT = "cty-b";

    private MutableClock clock;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-22T09:00:00Z"));
    }

    @Test
    void allowsActiveUserWithValidGrantAndMatchingAbacAndDeniesAbacMismatches() {
        Instant now = clock.instant();
        LocalUserRecord user = new LocalUserRecord(ISSUER, SUBJECT, TENANT, true, true, 1L);
        LocalGrantRecord grant = new LocalGrantRecord(
                "grant-1",
                "crm.order.approve",
                now.minusSeconds(60),
                now.plusSeconds(300),
                false,
                Map.of("branch", "B01", "maxAmount", 50_000_000L)
        );
        LocalGrantStore store = (iss, sub) -> Optional.of(new LocalGrantSnapshot(user, List.of(grant)));
        LocalAuthorizationService authz = new LocalAuthorizationService(store, Duration.ofSeconds(60), clock);
        VerifiedPrincipal principal = principalAt(now, "jti-1");

        // Matching branch and amount <= maxAmount -> 200 ALLOW
        GrantDecision allowed = authz.authorize(principal, "crm.order.approve",
                Map.of("branch", "B01", "amount", 20_000_000L));
        assertTrue(allowed.allowed());
        assertEquals(200, allowed.httpStatus());

        // Exact boundary amount == maxAmount -> 200 ALLOW
        GrantDecision boundary = authz.authorize(principal, "crm.order.approve",
                Map.of("branch", "B01", "amount", 50_000_000L));
        assertTrue(boundary.allowed());
        assertEquals(200, boundary.httpStatus());

        // Wrong branch (B02 != B01) -> 403 DENY
        GrantDecision wrongBranch = authz.authorize(principal, "crm.order.approve",
                Map.of("branch", "B02", "amount", 20_000_000L));
        assertFalse(wrongBranch.allowed());
        assertEquals(403, wrongBranch.httpStatus());

        // Amount exceeds maxAmount (60M > 50M) -> 403 DENY
        GrantDecision overLimit = authz.authorize(principal, "crm.order.approve",
                Map.of("branch", "B01", "amount", 60_000_000L));
        assertFalse(overLimit.allowed());
        assertEquals(403, overLimit.httpStatus());

        // Missing amount attribute when maxAmount constraint exists -> 403 DENY
        GrantDecision missingAmount = authz.authorize(principal, "crm.order.approve",
                Map.of("branch", "B01"));
        assertFalse(missingAmount.allowed());
        assertEquals(403, missingAmount.httpStatus());

        // Unrelated permission not granted -> 403 DENY
        GrantDecision missingPermission = authz.authorize(principal, "crm.order.delete",
                Map.of("branch", "B01", "amount", 1000L));
        assertFalse(missingPermission.allowed());
        assertEquals(403, missingPermission.httpStatus());
    }

    @Test
    void deniesMissingUserInactiveUserInactiveTenantAndZeroGrantsWith403() {
        Instant now = clock.instant();
        VerifiedPrincipal principal = principalAt(now, "jti-missing");

        // Missing user in local store -> 403 (never auto-grants)
        LocalAuthorizationService missingUserAuthz = new LocalAuthorizationService(
                (iss, sub) -> Optional.empty(), Duration.ofSeconds(60), clock);
        GrantDecision missing = missingUserAuthz.authorize(principal, "crm.customer.read", Map.of());
        assertFalse(missing.allowed());
        assertEquals(403, missing.httpStatus());

        // Active user with zero grants -> 403 (never auto-grants)
        LocalUserRecord zeroGrantUser = new LocalUserRecord(ISSUER, SUBJECT, TENANT, true, true, 1L);
        LocalAuthorizationService zeroGrantAuthz = new LocalAuthorizationService(
                (iss, sub) -> Optional.of(new LocalGrantSnapshot(zeroGrantUser, List.of())),
                Duration.ofSeconds(60), clock);
        GrantDecision zeroGrant = zeroGrantAuthz.authorize(principal, "crm.customer.read", Map.of());
        assertFalse(zeroGrant.allowed());
        assertEquals(403, zeroGrant.httpStatus());

        // Inactive user with otherwise valid grant -> 403
        LocalGrantRecord validGrant = new LocalGrantRecord(
                "grant-2", "crm.customer.read", now.minusSeconds(10), now.plusSeconds(600), false, Map.of());
        LocalUserRecord inactiveUser = new LocalUserRecord(ISSUER, SUBJECT, TENANT, false, true, 2L);
        LocalAuthorizationService inactiveUserAuthz = new LocalAuthorizationService(
                (iss, sub) -> Optional.of(new LocalGrantSnapshot(inactiveUser, List.of(validGrant))),
                Duration.ofSeconds(60), clock);
        GrantDecision inactiveUserDecision = inactiveUserAuthz.authorize(principal, "crm.customer.read", Map.of());
        assertFalse(inactiveUserDecision.allowed());
        assertEquals(403, inactiveUserDecision.httpStatus());

        // Inactive tenant with active user and valid grant -> 403
        LocalUserRecord inactiveTenantUser = new LocalUserRecord(ISSUER, SUBJECT, TENANT, true, false, 2L);
        LocalAuthorizationService inactiveTenantAuthz = new LocalAuthorizationService(
                (iss, sub) -> Optional.of(new LocalGrantSnapshot(inactiveTenantUser, List.of(validGrant))),
                Duration.ofSeconds(60), clock);
        GrantDecision inactiveTenantDecision = inactiveTenantAuthz.authorize(principal, "crm.customer.read", Map.of());
        assertFalse(inactiveTenantDecision.allowed());
        assertEquals(403, inactiveTenantDecision.httpStatus());
    }

    @Test
    void expiredGrantDeniedEvenWithFreshJwtAndExtendOrRevokeTakesEffectImmediatelyOnInvalidate() {
        Instant t0 = clock.instant();
        LocalUserRecord user = new LocalUserRecord(ISSUER, SUBJECT, TENANT, true, true, 1L);
        AtomicReference<LocalGrantRecord> grantRef = new AtomicReference<>(new LocalGrantRecord(
                "grant-exp",
                "crm.order.approve",
                t0.minusSeconds(10),
                t0.plusSeconds(10),
                false,
                Map.of("branch", "B01")
        ));
        LocalGrantStore store = (iss, sub) -> Optional.of(new LocalGrantSnapshot(user, List.of(grantRef.get())));
        LocalAuthorizationService authz = new LocalAuthorizationService(store, Duration.ofSeconds(60), clock);

        VerifiedPrincipal initialJwt = principalAt(t0, "jti-initial");
        assertEquals(200, authz.authorize(initialJwt, "crm.order.approve", Map.of("branch", "B01")).httpStatus());

        // Advance past grant validUntil (t+15s) and present a BRAND-NEW refreshed JWT -> STILL 403!
        clock.advance(Duration.ofSeconds(15));
        VerifiedPrincipal refreshedJwt = principalAt(clock.instant(), "jti-refreshed");
        GrantDecision expiredDecision = authz.authorize(refreshedJwt, "crm.order.approve", Map.of("branch", "B01"));
        assertFalse(expiredDecision.allowed());
        assertEquals(403, expiredDecision.httpStatus());

        // Extend grant validUntil in store + invalidateUser -> immediately 200 WITHOUT minting a new JWT!
        grantRef.set(new LocalGrantRecord(
                "grant-exp",
                "crm.order.approve",
                t0.minusSeconds(10),
                clock.instant().plusSeconds(120),
                false,
                Map.of("branch", "B01")
        ));
        authz.invalidateUser(ISSUER, SUBJECT);
        GrantDecision extendedDecision = authz.authorize(refreshedJwt, "crm.order.approve", Map.of("branch", "B01"));
        assertTrue(extendedDecision.allowed());
        assertEquals(200, extendedDecision.httpStatus());

        // Revoke grant in store + invalidateUser -> immediately 403 WITHOUT changing JWT!
        grantRef.set(new LocalGrantRecord(
                "grant-exp",
                "crm.order.approve",
                t0.minusSeconds(10),
                clock.instant().plusSeconds(120),
                true,
                Map.of("branch", "B01")
        ));
        authz.invalidateUser(ISSUER, SUBJECT);
        GrantDecision revokedDecision = authz.authorize(refreshedJwt, "crm.order.approve", Map.of("branch", "B01"));
        assertFalse(revokedDecision.allowed());
        assertEquals(403, revokedDecision.httpStatus());
    }

    @Test
    void cacheTtlNeverOutlivesGrantValidUntil() {
        Instant t0 = clock.instant();
        AtomicInteger loads = new AtomicInteger();
        AtomicBoolean storeDown = new AtomicBoolean(false);
        LocalUserRecord user = new LocalUserRecord(ISSUER, SUBJECT, TENANT, true, true, 1L);
        LocalGrantRecord shortGrant = new LocalGrantRecord(
                "grant-2s",
                "crm.order.read",
                t0.minusSeconds(5),
                t0.plusSeconds(2),
                false,
                Map.of()
        );
        LocalGrantStore store = (iss, sub) -> {
            loads.incrementAndGet();
            if (storeDown.get()) {
                throw new GrantStoreUnavailableException("DB connection lost");
            }
            return Optional.of(new LocalGrantSnapshot(user, List.of(shortGrant)));
        };
        // Default cache TTL is 60s, but grant expires in 2s
        LocalAuthorizationService authz = new LocalAuthorizationService(store, Duration.ofSeconds(60), clock);
        VerifiedPrincipal principal = principalAt(t0, "jti-short");

        // t=0: load from store -> ALLOW
        assertEquals(200, authz.authorize(principal, "crm.order.read", Map.of()).httpStatus());
        assertEquals(1, loads.get());

        // t+1s: served from cache -> ALLOW (no extra store load)
        clock.advance(Duration.ofSeconds(1));
        assertEquals(200, authz.authorize(principal, "crm.order.read", Map.of()).httpStatus());
        assertEquals(1, loads.get());

        // t+3s: cache TTL MUST have expired at t+2s -> reloads store and denies 403
        clock.advance(Duration.ofSeconds(2));
        GrantDecision expired = authz.authorize(principal, "crm.order.read", Map.of());
        assertFalse(expired.allowed());
        assertEquals(403, expired.httpStatus());
        assertEquals(2, loads.get(), "Cache entry must expire no later than grant validUntil");

        // Verify also that if store fails at t+3s after cache expired at t+2s, it fails closed 503
        authz.invalidateUser(ISSUER, SUBJECT);
        clock.set(t0);
        assertEquals(200, authz.authorize(principal, "crm.order.read", Map.of()).httpStatus());
        storeDown.set(true);
        clock.advance(Duration.ofSeconds(3));
        GrantDecision unavailable = authz.authorize(principal, "crm.order.read", Map.of());
        assertFalse(unavailable.allowed());
        assertEquals(503, unavailable.httpStatus());
    }

    @Test
    void grantStoreUnavailableFailsClosed503WhenCacheAbsentOrExpired() {
        Instant t0 = clock.instant();
        AtomicBoolean storeDown = new AtomicBoolean(true);
        LocalUserRecord user = new LocalUserRecord(ISSUER, SUBJECT, TENANT, true, true, 1L);
        LocalGrantRecord grant = new LocalGrantRecord(
                "grant-db", "crm.customer.read", t0.minusSeconds(10), t0.plusSeconds(300), false, Map.of());
        LocalGrantStore store = (iss, sub) -> {
            if (storeDown.get()) {
                throw new GrantStoreUnavailableException("Postgres timeout");
            }
            return Optional.of(new LocalGrantSnapshot(user, List.of(grant)));
        };
        LocalAuthorizationService authz = new LocalAuthorizationService(store, Duration.ofSeconds(30), clock);
        VerifiedPrincipal principal = principalAt(t0, "jti-db");

        // Cold cache + DB unavailable -> 503
        GrantDecision coldOutage = authz.authorize(principal, "crm.customer.read", Map.of());
        assertFalse(coldOutage.allowed());
        assertEquals(503, coldOutage.httpStatus());

        // Recover DB, warm cache (30s TTL)
        storeDown.set(false);
        assertEquals(200, authz.authorize(principal, "crm.customer.read", Map.of()).httpStatus());

        // DB goes down again -> within 30s cache TTL still served
        storeDown.set(true);
        clock.advance(Duration.ofSeconds(10));
        assertEquals(200, authz.authorize(principal, "crm.customer.read", Map.of()).httpStatus());

        // Advance past 30s cache TTL -> fails closed 503
        clock.advance(Duration.ofSeconds(25));
        GrantDecision expiredCacheOutage = authz.authorize(principal, "crm.customer.read", Map.of());
        assertFalse(expiredCacheOutage.allowed());
        assertEquals(503, expiredCacheOutage.httpStatus());
    }

    @Test
    void invalidateTenantEvictsOnlyTargetTenantAndCacheRemainsBounded() {
        Instant t0 = clock.instant();
        Map<String, LocalGrantSnapshot> db = new ConcurrentHashMap<>();
        AtomicInteger loads = new AtomicInteger();

        LocalGrantRecord readGrant = new LocalGrantRecord(
                "g-read", "crm.customer.read", t0.minusSeconds(5), t0.plusSeconds(300), false, Map.of());
        db.put("sub-a", new LocalGrantSnapshot(
                new LocalUserRecord(ISSUER, "sub-a", "cty-a", true, true, 1L), List.of(readGrant)));
        db.put("sub-b", new LocalGrantSnapshot(
                new LocalUserRecord(ISSUER, "sub-b", "cty-b", true, true, 1L), List.of(readGrant)));

        LocalGrantStore store = (iss, sub) -> {
            loads.incrementAndGet();
            return Optional.ofNullable(db.get(sub));
        };
        LocalAuthorizationService authz = new LocalAuthorizationService(store, Duration.ofSeconds(60), clock, 5);

        VerifiedPrincipal pA = new VerifiedPrincipal(ISSUER, "sub-a", "sid-a", List.of("demo-crm"),
                t0, t0.plusSeconds(300), "jti-a", t0);
        VerifiedPrincipal pB = new VerifiedPrincipal(ISSUER, "sub-b", "sid-b", List.of("demo-crm"),
                t0, t0.plusSeconds(300), "jti-b", t0);

        assertEquals(200, authz.authorize(pA, "crm.customer.read", Map.of()).httpStatus());
        assertEquals(200, authz.authorize(pB, "crm.customer.read", Map.of()).httpStatus());
        assertEquals(2, loads.get());

        // Disable cty-a tenant and invalidate only cty-a
        db.put("sub-a", new LocalGrantSnapshot(
                new LocalUserRecord(ISSUER, "sub-a", "cty-a", true, false, 2L), List.of(readGrant)));
        authz.invalidateTenant("cty-a");

        assertEquals(403, authz.authorize(pA, "crm.customer.read", Map.of()).httpStatus());
        assertEquals(3, loads.get());
        // cty-b remained cached
        assertEquals(200, authz.authorize(pB, "crm.customer.read", Map.of()).httpStatus());
        assertEquals(3, loads.get());

        // Bounded cache cap enforcement (maxCacheEntries = 5)
        for (int i = 0; i < 12; i++) {
            String sub = "sub-cap-" + i;
            db.put(sub, new LocalGrantSnapshot(
                    new LocalUserRecord(ISSUER, sub, "cty-cap", true, true, 1L), List.of(readGrant)));
            VerifiedPrincipal p = new VerifiedPrincipal(ISSUER, sub, "sid-" + i, List.of("demo-crm"),
                    t0, t0.plusSeconds(300), "jti-" + i, t0);
            assertEquals(200, authz.authorize(p, "crm.customer.read", Map.of()).httpStatus());
        }
        assertTrue(authz.getCachedEntryCount() <= 5,
                "Grant cache must stay bounded at maxCacheEntries=5, was " + authz.getCachedEntryCount());
    }

    private VerifiedPrincipal principalAt(Instant now, String jti) {
        return new VerifiedPrincipal(
                ISSUER,
                SUBJECT,
                "sid-1",
                List.of("demo-crm"),
                now,
                now.plusSeconds(300),
                jti,
                now
        );
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        void set(Instant instant) {
            this.current = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
