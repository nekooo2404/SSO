package vn.company.sso.crm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@ConfigurationProperties(prefix = "crm")
public class CrmProperties {

    private Sso sso = new Sso();

    public Sso getSso() {
        return sso;
    }

    public void setSso(Sso sso) {
        this.sso = sso != null ? sso : new Sso();
    }

    public static class Sso {
        private List<String> trustedIssuers = new ArrayList<>(List.of("https://login.sso.local/realms/cty-b"));
        private String expectedAudience = "demo-crm";
        private String tenantSlug = "cty-b";
        private UUID applicationId = UUID.fromString("00000000-0000-0000-0000-000000000000");
        private String consumerAppCode = "demo-crm";
        private String lifecycleExchange = "sso.lifecycle.exchange";
        private String lifecycleDlx = "sso.lifecycle.dlx";
        private String lifecycleQueue = "sso.app.crm.events";
        private String ackQueue = "sso.ack.queue";
        private Duration permissionCacheTtl = Duration.ofMinutes(1);
        private Duration jwksCacheTtl = Duration.ofMinutes(30);
        private Duration jwksStaleWindow = Duration.ofMinutes(30);
        private Duration jwksHttpTimeout = Duration.ofSeconds(5);
        private Duration logoutTokenMaxAge = Duration.ofMinutes(5);
        private Map<String, String> issuerJwksUriOverrides = new LinkedHashMap<>();

        public List<String> getTrustedIssuers() {
            return trustedIssuers;
        }

        public void setTrustedIssuers(List<String> trustedIssuers) {
            this.trustedIssuers = trustedIssuers != null ? trustedIssuers : new ArrayList<>();
        }

        public String getExpectedAudience() {
            return expectedAudience;
        }

        public void setExpectedAudience(String expectedAudience) {
            this.expectedAudience = expectedAudience;
        }

        public String getTenantSlug() {
            return tenantSlug;
        }

        public void setTenantSlug(String tenantSlug) {
            this.tenantSlug = tenantSlug;
        }

        public UUID getApplicationId() {
            return applicationId;
        }

        public void setApplicationId(UUID applicationId) {
            this.applicationId = applicationId;
        }

        public String getConsumerAppCode() {
            return consumerAppCode;
        }

        public void setConsumerAppCode(String consumerAppCode) {
            this.consumerAppCode = consumerAppCode;
        }

        public String getLifecycleExchange() {
            return lifecycleExchange;
        }

        public void setLifecycleExchange(String lifecycleExchange) {
            this.lifecycleExchange = lifecycleExchange;
        }

        public String getLifecycleDlx() {
            return lifecycleDlx;
        }

        public void setLifecycleDlx(String lifecycleDlx) {
            this.lifecycleDlx = lifecycleDlx;
        }

        public String getLifecycleQueue() {
            return lifecycleQueue;
        }

        public void setLifecycleQueue(String lifecycleQueue) {
            this.lifecycleQueue = lifecycleQueue;
        }

        public String getAckQueue() {
            return ackQueue;
        }

        public void setAckQueue(String ackQueue) {
            this.ackQueue = ackQueue;
        }

        public Duration getPermissionCacheTtl() {
            return permissionCacheTtl;
        }

        public void setPermissionCacheTtl(Duration permissionCacheTtl) {
            this.permissionCacheTtl = permissionCacheTtl;
        }

        public Duration getJwksCacheTtl() {
            return jwksCacheTtl;
        }

        public void setJwksCacheTtl(Duration jwksCacheTtl) {
            this.jwksCacheTtl = jwksCacheTtl;
        }

        public Duration getJwksStaleWindow() {
            return jwksStaleWindow;
        }

        public void setJwksStaleWindow(Duration jwksStaleWindow) {
            this.jwksStaleWindow = jwksStaleWindow;
        }

        public Duration getJwksHttpTimeout() {
            return jwksHttpTimeout;
        }

        public void setJwksHttpTimeout(Duration jwksHttpTimeout) {
            this.jwksHttpTimeout = jwksHttpTimeout;
        }

        public Duration getLogoutTokenMaxAge() {
            return logoutTokenMaxAge;
        }

        public void setLogoutTokenMaxAge(Duration logoutTokenMaxAge) {
            this.logoutTokenMaxAge = logoutTokenMaxAge;
        }

        public Map<String, String> getIssuerJwksUriOverrides() {
            return issuerJwksUriOverrides;
        }

        public void setIssuerJwksUriOverrides(Map<String, String> issuerJwksUriOverrides) {
            this.issuerJwksUriOverrides = issuerJwksUriOverrides != null ? issuerJwksUriOverrides : new LinkedHashMap<>();
        }
    }
}
