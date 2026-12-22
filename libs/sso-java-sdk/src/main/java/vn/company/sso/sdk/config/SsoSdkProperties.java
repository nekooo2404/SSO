package vn.company.sso.sdk.config;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Configuration properties for Enterprise SSO Java SDK.
 * Pure Java bean with secure defaults so it can be used standalone or bound via Spring Boot.
 */
public class SsoSdkProperties {

    public static final Set<String> HARD_ALLOWED_ALGORITHMS = Set.of("RS256", "ES256");

    private Set<String> trustedIssuers = Set.of();
    private String expectedAudience;
    private Set<String> allowedAlgorithms = HARD_ALLOWED_ALGORITHMS;
    private Duration clockSkew = Duration.ofSeconds(30);

    private Duration jwksCacheTtl = Duration.ofMinutes(30);
    private Duration jwksForceRefreshCooldown = Duration.ofSeconds(30);
    private Duration jwksNegativeCacheTtl = Duration.ofSeconds(60);
    private Duration jwksStaleWindow = Duration.ofMinutes(30);
    private Duration jwksHttpTimeout = Duration.ofSeconds(5);
    private Map<String, String> issuerJwksUriOverrides = Map.of();

    private Duration appIdleTimeout = Duration.ofMinutes(30);
    private Duration refreshWindowMin = Duration.ofSeconds(30);
    private Duration refreshWindowMax = Duration.ofSeconds(60);
    private int circuitBreakerFailureThreshold = 3;
    private Duration circuitBreakerOpenDuration = Duration.ofSeconds(30);

    private Duration permissionCacheTtl = Duration.ofMinutes(1);
    private Duration logoutTokenMaxAge = Duration.ofMinutes(5);

    public Set<String> getTrustedIssuers() {
        return trustedIssuers;
    }

    public void setTrustedIssuers(Set<String> trustedIssuers) {
        if (trustedIssuers == null) {
            this.trustedIssuers = Set.of();
            return;
        }
        Set<String> sanitized = new LinkedHashSet<>();
        for (String issuer : trustedIssuers) {
            if (issuer != null && !issuer.isBlank()) {
                sanitized.add(issuer.trim());
            }
        }
        this.trustedIssuers = Collections.unmodifiableSet(sanitized);
    }

    public String getExpectedAudience() {
        return expectedAudience;
    }

    public void setExpectedAudience(String expectedAudience) {
        this.expectedAudience = expectedAudience == null ? null : expectedAudience.trim();
    }

    public Set<String> getAllowedAlgorithms() {
        return allowedAlgorithms;
    }

    public void setAllowedAlgorithms(Set<String> allowedAlgorithms) {
        if (allowedAlgorithms == null || allowedAlgorithms.isEmpty()) {
            throw new IllegalArgumentException("allowedAlgorithms must not be empty");
        }
        Set<String> sanitized = new LinkedHashSet<>();
        for (String alg : allowedAlgorithms) {
            if (alg == null || !HARD_ALLOWED_ALGORITHMS.contains(alg)) {
                throw new IllegalArgumentException(
                        "Disallowed JWT algorithm '" + alg + "'. Only RS256 and ES256 are permitted.");
            }
            sanitized.add(alg);
        }
        this.allowedAlgorithms = Collections.unmodifiableSet(sanitized);
    }

    public Duration getClockSkew() {
        return clockSkew;
    }

    public void setClockSkew(Duration clockSkew) {
        this.clockSkew = requireNonNegative(clockSkew, "clockSkew");
    }

    public Duration getJwksCacheTtl() {
        return jwksCacheTtl;
    }

    public void setJwksCacheTtl(Duration jwksCacheTtl) {
        this.jwksCacheTtl = requirePositive(jwksCacheTtl, "jwksCacheTtl");
    }

    public Duration getJwksForceRefreshCooldown() {
        return jwksForceRefreshCooldown;
    }

    public void setJwksForceRefreshCooldown(Duration jwksForceRefreshCooldown) {
        this.jwksForceRefreshCooldown = requireNonNegative(jwksForceRefreshCooldown, "jwksForceRefreshCooldown");
    }

    public Duration getJwksNegativeCacheTtl() {
        return jwksNegativeCacheTtl;
    }

    public void setJwksNegativeCacheTtl(Duration jwksNegativeCacheTtl) {
        this.jwksNegativeCacheTtl = requireNonNegative(jwksNegativeCacheTtl, "jwksNegativeCacheTtl");
    }

    public Duration getJwksStaleWindow() {
        return jwksStaleWindow;
    }

    public void setJwksStaleWindow(Duration jwksStaleWindow) {
        this.jwksStaleWindow = requireNonNegative(jwksStaleWindow, "jwksStaleWindow");
    }

    public Duration getJwksHttpTimeout() {
        return jwksHttpTimeout;
    }

    public void setJwksHttpTimeout(Duration jwksHttpTimeout) {
        this.jwksHttpTimeout = requirePositive(jwksHttpTimeout, "jwksHttpTimeout");
    }

    public Map<String, String> getIssuerJwksUriOverrides() {
        return issuerJwksUriOverrides;
    }

    public void setIssuerJwksUriOverrides(Map<String, String> issuerJwksUriOverrides) {
        if (issuerJwksUriOverrides == null) {
            this.issuerJwksUriOverrides = Map.of();
            return;
        }
        this.issuerJwksUriOverrides = Collections.unmodifiableMap(new LinkedHashMap<>(issuerJwksUriOverrides));
    }

    public Duration getAppIdleTimeout() {
        return appIdleTimeout;
    }

    public void setAppIdleTimeout(Duration appIdleTimeout) {
        this.appIdleTimeout = requirePositive(appIdleTimeout, "appIdleTimeout");
    }

    public Duration getRefreshWindowMin() {
        return refreshWindowMin;
    }

    public void setRefreshWindowMin(Duration refreshWindowMin) {
        this.refreshWindowMin = requireNonNegative(refreshWindowMin, "refreshWindowMin");
    }

    public Duration getRefreshWindowMax() {
        return refreshWindowMax;
    }

    public void setRefreshWindowMax(Duration refreshWindowMax) {
        this.refreshWindowMax = requireNonNegative(refreshWindowMax, "refreshWindowMax");
    }

    public int getCircuitBreakerFailureThreshold() {
        return circuitBreakerFailureThreshold;
    }

    public void setCircuitBreakerFailureThreshold(int circuitBreakerFailureThreshold) {
        if (circuitBreakerFailureThreshold <= 0) {
            throw new IllegalArgumentException("circuitBreakerFailureThreshold must be > 0");
        }
        this.circuitBreakerFailureThreshold = circuitBreakerFailureThreshold;
    }

    public Duration getCircuitBreakerOpenDuration() {
        return circuitBreakerOpenDuration;
    }

    public void setCircuitBreakerOpenDuration(Duration circuitBreakerOpenDuration) {
        this.circuitBreakerOpenDuration = requirePositive(circuitBreakerOpenDuration, "circuitBreakerOpenDuration");
    }

    public Duration getPermissionCacheTtl() {
        return permissionCacheTtl;
    }

    public void setPermissionCacheTtl(Duration permissionCacheTtl) {
        this.permissionCacheTtl = requirePositive(permissionCacheTtl, "permissionCacheTtl");
    }

    public Duration getLogoutTokenMaxAge() {
        return logoutTokenMaxAge;
    }

    public void setLogoutTokenMaxAge(Duration logoutTokenMaxAge) {
        this.logoutTokenMaxAge = requirePositive(logoutTokenMaxAge, "logoutTokenMaxAge");
    }

    private static Duration requireNonNegative(Duration duration, String name) {
        Objects.requireNonNull(duration, name + " must not be null");
        if (duration.isNegative()) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
        return duration;
    }

    private static Duration requirePositive(Duration duration, String name) {
        Objects.requireNonNull(duration, name + " must not be null");
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }
}
