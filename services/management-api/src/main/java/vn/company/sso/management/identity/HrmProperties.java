package vn.company.sso.management.identity;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "sso.hrm")
public class HrmProperties {

    private boolean authoritativeOnly = true;
    private QSystemProperties qsystem = new QSystemProperties();

    public boolean isAuthoritativeOnly() {
        return authoritativeOnly;
    }

    public void setAuthoritativeOnly(boolean authoritativeOnly) {
        this.authoritativeOnly = authoritativeOnly;
    }

    public QSystemProperties getQsystem() {
        return qsystem;
    }

    public void setQsystem(QSystemProperties qsystem) {
        this.qsystem = qsystem != null ? qsystem : new QSystemProperties();
    }

    public static class QSystemProperties {
        private boolean enabled = false;
        private String baseUrl = "http://infra-api-1:3001";
        private String tenantSlug = "cty-b";
        private long reconcileFixedDelayMs = 300_000L;
        private long reconcileInitialDelayMs = 15_000L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getTenantSlug() {
            return tenantSlug;
        }

        public void setTenantSlug(String tenantSlug) {
            this.tenantSlug = tenantSlug;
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
    }
}
