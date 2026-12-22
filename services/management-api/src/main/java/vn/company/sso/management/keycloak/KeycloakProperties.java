package vn.company.sso.management.keycloak;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "sso.keycloak")
public class KeycloakProperties {

    private String baseUrl = "http://127.0.0.1:8080";
    private String publicBaseUrl = "https://login.sso.local";
    private String tokenRealm = "master";
    private String adminSecretPath = "sso/keycloak/admin";
    private long reconcileFixedDelayMs = 30000L;
    private long reconcileInitialDelayMs = 30000L;
    private int reconcileMaxAttempts = 5;
    private long reconcileBackoffSeconds = 30L;

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
    }

    public String getTokenRealm() {
        return tokenRealm;
    }

    public void setTokenRealm(String tokenRealm) {
        this.tokenRealm = tokenRealm;
    }

    public String getAdminSecretPath() {
        return adminSecretPath;
    }

    public void setAdminSecretPath(String adminSecretPath) {
        this.adminSecretPath = adminSecretPath;
    }

    public long getReconcileFixedDelayMs() {
        return reconcileFixedDelayMs;
    }

    public void setReconcileFixedDelayMs(long reconcileFixedDelayMs) {
        this.reconcileFixedDelayMs = reconcileFixedDelayMs;
    }

    public long getReconcileInitialDelayMs() {
        return reconcileInitialDelayMs;
    }

    public void setReconcileInitialDelayMs(long reconcileInitialDelayMs) {
        this.reconcileInitialDelayMs = reconcileInitialDelayMs;
    }

    public int getReconcileMaxAttempts() {
        return reconcileMaxAttempts;
    }

    public void setReconcileMaxAttempts(int reconcileMaxAttempts) {
        this.reconcileMaxAttempts = reconcileMaxAttempts;
    }

    public long getReconcileBackoffSeconds() {
        return reconcileBackoffSeconds;
    }

    public void setReconcileBackoffSeconds(long reconcileBackoffSeconds) {
        this.reconcileBackoffSeconds = reconcileBackoffSeconds;
    }
}
