package vn.company.sso.sdk.authz;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.company.sso.sdk.config.SsoSdkProperties;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Local application-owned RBAC/ABAC grant engine with bounded TTL caching.
 * <ul>
 *     <li>Never auto-grants permissions when user or grant is missing, inactive, revoked, or expired.</li>
 *     <li>Cache TTL is strictly bounded by {@code min(defaultCacheTtl, minActiveGrantRemainingTtl)}.</li>
 *     <li>Re-evaluates {@code validFrom}/{@code validUntil} and ABAC scope on every call so expired grants
 *         never pass even within a cached snapshot and refreshing a JWT never extends an expired grant.</li>
 *     <li>Fails closed with HTTP 503 when {@link LocalGrantStore} is unavailable and cache is absent/expired.</li>
 * </ul>
 */
public class LocalAuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(LocalAuthorizationService.class);
    public static final Duration DEFAULT_CACHE_TTL = Duration.ofMinutes(1);
    public static final int DEFAULT_MAX_CACHE_ENTRIES = 10_000;
    private static final int OPPORTUNISTIC_PRUNE_INTERVAL = 64;

    private final LocalGrantStore grantStore;
    private final Duration defaultCacheTtl;
    private final Clock clock;
    private final int maxCacheEntries;

    private final ConcurrentHashMap<UserKey, CachedSnapshotEntry> cache = new ConcurrentHashMap<>();
    private final AtomicInteger operationCounter = new AtomicInteger();
    private final AtomicLong invalidationGeneration = new AtomicLong();

    public LocalAuthorizationService(LocalGrantStore grantStore) {
        this(grantStore, DEFAULT_CACHE_TTL, Clock.systemUTC(), DEFAULT_MAX_CACHE_ENTRIES);
    }

    public LocalAuthorizationService(LocalGrantStore grantStore, SsoSdkProperties properties, Clock clock) {
        this(grantStore,
                Objects.requireNonNull(properties, "properties must not be null").getPermissionCacheTtl(),
                clock,
                DEFAULT_MAX_CACHE_ENTRIES);
    }

    public LocalAuthorizationService(LocalGrantStore grantStore, Duration defaultCacheTtl) {
        this(grantStore, defaultCacheTtl, Clock.systemUTC(), DEFAULT_MAX_CACHE_ENTRIES);
    }

    public LocalAuthorizationService(LocalGrantStore grantStore, Duration defaultCacheTtl, Clock clock) {
        this(grantStore, defaultCacheTtl, clock, DEFAULT_MAX_CACHE_ENTRIES);
    }

    public LocalAuthorizationService(
            LocalGrantStore grantStore,
            Duration defaultCacheTtl,
            Clock clock,
            int maxCacheEntries
    ) {
        this.grantStore = Objects.requireNonNull(grantStore, "grantStore must not be null");
        this.defaultCacheTtl = Objects.requireNonNull(defaultCacheTtl, "defaultCacheTtl must not be null");
        if (defaultCacheTtl.isNegative() || defaultCacheTtl.isZero()) {
            throw new IllegalArgumentException("defaultCacheTtl must be positive");
        }
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        if (maxCacheEntries <= 0) {
            throw new IllegalArgumentException("maxCacheEntries must be > 0");
        }
        this.maxCacheEntries = maxCacheEntries;
    }

    /**
     * Evaluates whether {@code principal} has an active, non-revoked, non-expired grant for
     * {@code requiredPermission} satisfying all ABAC constraints against {@code resourceAttributes}.
     */
    public GrantDecision authorize(
            VerifiedPrincipal principal,
            String requiredPermission,
            Map<String, Object> resourceAttributes
    ) {
        if (principal == null
                || principal.issuer() == null || principal.issuer().isBlank()
                || principal.subject() == null || principal.subject().isBlank()) {
            return GrantDecision.forbid("MISSING_PRINCIPAL");
        }
        if (requiredPermission == null || requiredPermission.isBlank()) {
            return GrantDecision.forbid("MISSING_REQUIRED_PERMISSION");
        }

        Instant now = clock.instant();
        maybeOpportunisticPrune(now);

        UserKey key = new UserKey(principal.issuer(), principal.subject());
        LocalGrantSnapshot snapshot;

        CachedSnapshotEntry cached = cache.get(key);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            snapshot = cached.snapshot();
        } else {
            if (cached != null) {
                cache.remove(key, cached);
            }
            long genBeforeLoad = invalidationGeneration.get();
            Optional<LocalGrantSnapshot> loaded;
            try {
                loaded = grantStore.loadUserAndGrants(principal.issuer(), principal.subject());
            } catch (GrantStoreUnavailableException ex) {
                log.warn("LocalGrantStore unavailable for ({}, {}): {}",
                        principal.issuer(), principal.subject(), ex.getMessage());
                return GrantDecision.serviceUnavailable("GRANT_STORE_UNAVAILABLE");
            }
            if (loaded == null || loaded.isEmpty() || loaded.get().user() == null) {
                return GrantDecision.forbid("USER_NOT_FOUND");
            }
            snapshot = loaded.get();
            if (invalidationGeneration.get() == genBeforeLoad) {
                cacheSnapshot(key, snapshot, now, genBeforeLoad);
            }
        }

        return evaluateSnapshot(snapshot, requiredPermission,
                resourceAttributes == null ? Map.of() : resourceAttributes, now);
    }

    public void invalidateUser(String issuer, String subject) {
        if (issuer == null || subject == null) {
            return;
        }
        invalidationGeneration.incrementAndGet();
        cache.remove(new UserKey(issuer, subject));
    }

    public void invalidateTenant(String tenantSlug) {
        if (tenantSlug == null || tenantSlug.isBlank()) {
            return;
        }
        invalidationGeneration.incrementAndGet();
        for (Map.Entry<UserKey, CachedSnapshotEntry> entry : cache.entrySet()) {
            CachedSnapshotEntry value = entry.getValue();
            if (value != null
                    && value.snapshot().user() != null
                    && tenantSlug.equals(value.snapshot().user().tenantSlug())) {
                cache.remove(entry.getKey(), value);
            }
        }
    }

    public void pruneExpired(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        for (Map.Entry<UserKey, CachedSnapshotEntry> entry : cache.entrySet()) {
            CachedSnapshotEntry value = entry.getValue();
            if (value == null || !now.isBefore(value.expiresAt())) {
                cache.remove(entry.getKey(), value);
            }
        }
    }

    public int getCachedEntryCount() {
        return cache.size();
    }

    private void cacheSnapshot(UserKey key, LocalGrantSnapshot snapshot, Instant now, long expectedGeneration) {
        Instant expiresAt = computeCacheExpiresAt(snapshot, now);
        if (!now.isBefore(expiresAt)) {
            return;
        }
        if (!cache.containsKey(key) && cache.size() >= maxCacheEntries) {
            pruneExpired(now);
            enforceCap(maxCacheEntries - 1, key);
        }
        CachedSnapshotEntry entry = new CachedSnapshotEntry(snapshot, expiresAt);
        cache.put(key, entry);
        // Re-check generation after put so a concurrent invalidation can never be overwritten by a stale load
        if (invalidationGeneration.get() != expectedGeneration) {
            cache.remove(key, entry);
            return;
        }
        if (cache.size() > maxCacheEntries) {
            enforceCap(maxCacheEntries, key);
        }
    }

    private Instant computeCacheExpiresAt(LocalGrantSnapshot snapshot, Instant now) {
        Instant expiresAt = now.plus(defaultCacheTtl);
        for (LocalGrantRecord grant : snapshot.grants()) {
            if (grant == null || grant.revoked() || grant.validUntil() == null) {
                continue;
            }
            // Cap cache expiry by the earliest non-revoked grant validUntil that has not yet expired
            if (!grant.validUntil().isBefore(now) && grant.validUntil().isBefore(expiresAt)) {
                expiresAt = grant.validUntil();
            }
        }
        return expiresAt;
    }

    private GrantDecision evaluateSnapshot(
            LocalGrantSnapshot snapshot,
            String requiredPermission,
            Map<String, Object> resourceAttributes,
            Instant now
    ) {
        LocalUserRecord user = snapshot.user();
        if (user == null) {
            return GrantDecision.forbid("USER_NOT_FOUND");
        }
        if (!user.tenantActive()) {
            return GrantDecision.forbid("TENANT_INACTIVE");
        }
        if (!user.active()) {
            return GrantDecision.forbid("USER_INACTIVE");
        }

        boolean matchedPermission = false;
        boolean matchedNonRevoked = false;
        boolean matchedTimeWindow = false;

        for (LocalGrantRecord grant : snapshot.grants()) {
            if (grant == null || !requiredPermission.equals(grant.permission())) {
                continue;
            }
            matchedPermission = true;
            if (grant.revoked()) {
                continue;
            }
            matchedNonRevoked = true;
            if (!isWithinValidityWindow(grant, now)) {
                continue;
            }
            matchedTimeWindow = true;
            if (matchesAbacScope(grant.abacScope(), resourceAttributes)) {
                return GrantDecision.allow("ALLOW");
            }
        }

        if (!matchedPermission) {
            return GrantDecision.forbid("NO_MATCHING_GRANT");
        }
        if (!matchedNonRevoked) {
            return GrantDecision.forbid("GRANT_REVOKED");
        }
        if (!matchedTimeWindow) {
            return GrantDecision.forbid("GRANT_EXPIRED");
        }
        return GrantDecision.forbid("ABAC_DENIED");
    }

    private static boolean isWithinValidityWindow(LocalGrantRecord grant, Instant now) {
        if (grant.validFrom() != null && now.isBefore(grant.validFrom())) {
            return false;
        }
        if (grant.validUntil() != null && now.isAfter(grant.validUntil())) {
            return false;
        }
        return true;
    }

    private static boolean matchesAbacScope(Map<String, Object> abacScope, Map<String, Object> resourceAttributes) {
        if (abacScope == null || abacScope.isEmpty()) {
            return true;
        }
        for (Map.Entry<String, Object> constraint : abacScope.entrySet()) {
            String key = constraint.getKey();
            Object expected = constraint.getValue();
            if (expected == null) {
                continue;
            }
            if ("maxAmount".equals(key)) {
                if (!(expected instanceof Number maxNumber)) {
                    return false;
                }
                Object actualAmount = resourceAttributes.get("amount");
                if (!(actualAmount instanceof Number actualNumber)) {
                    return false;
                }
                BigDecimal maxBd = toBigDecimal(maxNumber);
                BigDecimal actualBd = toBigDecimal(actualNumber);
                if (maxBd == null || actualBd == null || actualBd.compareTo(maxBd) > 0) {
                    return false;
                }
            } else {
                Object actualValue = resourceAttributes.get(key);
                if (actualValue == null) {
                    return false;
                }
                if (!attributeMatches(expected, actualValue)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean attributeMatches(Object expected, Object actual) {
        if (expected instanceof Collection<?> allowedValues && !(actual instanceof Collection<?>)) {
            for (Object candidate : allowedValues) {
                if (valuesEqual(candidate, actual)) {
                    return true;
                }
            }
            return false;
        }
        return valuesEqual(expected, actual);
    }

    private static boolean valuesEqual(Object expected, Object actual) {
        if (expected instanceof Number n1 && actual instanceof Number n2) {
            BigDecimal bd1 = toBigDecimal(n1);
            BigDecimal bd2 = toBigDecimal(n2);
            return bd1 != null && bd2 != null && bd1.compareTo(bd2) == 0;
        }
        return Objects.equals(expected, actual);
    }

    private static BigDecimal toBigDecimal(Number number) {
        if (number instanceof BigDecimal bd) {
            return bd;
        }
        if (number instanceof Byte || number instanceof Short
                || number instanceof Integer || number instanceof Long) {
            return BigDecimal.valueOf(number.longValue());
        }
        if (number instanceof BigInteger bi) {
            return new BigDecimal(bi);
        }
        double d = number.doubleValue();
        if (!Double.isFinite(d)) {
            return null;
        }
        return BigDecimal.valueOf(d);
    }

    private void maybeOpportunisticPrune(Instant now) {
        int count = operationCounter.incrementAndGet();
        if ((count & (OPPORTUNISTIC_PRUNE_INTERVAL - 1)) == 0 || cache.size() > maxCacheEntries) {
            pruneExpired(now);
        }
    }

    private void enforceCap(int targetMaxSize, UserKey protectedKey) {
        while (cache.size() > targetMaxSize) {
            UserKey earliestKey = null;
            CachedSnapshotEntry earliestEntry = null;
            for (Map.Entry<UserKey, CachedSnapshotEntry> entry : cache.entrySet()) {
                if (Objects.equals(entry.getKey(), protectedKey)) {
                    continue;
                }
                CachedSnapshotEntry val = entry.getValue();
                if (val == null) {
                    continue;
                }
                if (earliestEntry == null || val.expiresAt().isBefore(earliestEntry.expiresAt())) {
                    earliestEntry = val;
                    earliestKey = entry.getKey();
                }
            }
            if (earliestKey == null) {
                break;
            }
            cache.remove(earliestKey, earliestEntry);
        }
    }

    private record UserKey(String issuer, String subject) {
    }

    private record CachedSnapshotEntry(LocalGrantSnapshot snapshot, Instant expiresAt) {
    }
}
