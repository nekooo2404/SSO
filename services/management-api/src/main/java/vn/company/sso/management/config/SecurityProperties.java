package vn.company.sso.management.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "sso.security")
public class SecurityProperties {

    private String platformIssuer = "https://login.sso.local/realms/platform";
    private String hrmAudience = "management-api";
    private String hrmRequiredScope = "hrm:sync";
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

    public List<String> getTrustedIssuers() {
        return trustedIssuers;
    }

    public void setTrustedIssuers(List<String> trustedIssuers) {
        this.trustedIssuers = trustedIssuers != null ? new ArrayList<>(trustedIssuers) : new ArrayList<>();
    }
}
