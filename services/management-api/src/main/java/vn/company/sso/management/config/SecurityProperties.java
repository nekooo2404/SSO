package vn.company.sso.management.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "sso.security")
public class SecurityProperties {

    private String platformIssuer = "https://login.sso.local/realms/platform";
    private String hrmAudience = "management-api";
    private String hrmRequiredScope = "hrm:sync";
    private boolean adminBearerEnabled = true;
    private String adminAudience = "sso-management-admin-api";
    private String adminRequiredScope = "sso:admin";
    private List<String> trustedIssuers = new ArrayList<>();

    public String getPlatformIssuer() {
        return platformIssuer;
    }

    public void setPlatformIssuer(String platformIssuer) {
        this.platformIssuer = platformIssuer;
    }

    public String getHrmAudience() {
        return hrmAudience;
    }

    public void setHrmAudience(String hrmAudience) {
        this.hrmAudience = hrmAudience;
    }

    public String getHrmRequiredScope() {
        return hrmRequiredScope;
    }

    public void setHrmRequiredScope(String hrmRequiredScope) {
        this.hrmRequiredScope = hrmRequiredScope;
    }

    public boolean isAdminBearerEnabled() {
        return adminBearerEnabled;
    }

    public void setAdminBearerEnabled(boolean adminBearerEnabled) {
        this.adminBearerEnabled = adminBearerEnabled;
    }

    public String getAdminAudience() {
        return adminAudience;
    }

    public void setAdminAudience(String adminAudience) {
        this.adminAudience = adminAudience;
    }

    public String getAdminRequiredScope() {
        return adminRequiredScope;
    }

    public void setAdminRequiredScope(String adminRequiredScope) {
        this.adminRequiredScope = adminRequiredScope;
    }

    public List<String> getTrustedIssuers() {
        return trustedIssuers;
    }

    public void setTrustedIssuers(List<String> trustedIssuers) {
        this.trustedIssuers = trustedIssuers != null ? new ArrayList<>(trustedIssuers) : new ArrayList<>();
    }
}
