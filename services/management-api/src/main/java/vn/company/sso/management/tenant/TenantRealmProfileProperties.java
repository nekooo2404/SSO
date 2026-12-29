package vn.company.sso.management.tenant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "sso.realm")
public class TenantRealmProfileProperties {

    private String portalBaseUrl = "https://admin.sso.local";
    private String adminApiAudience = "sso-management-admin-api";
    private String adminApiScope = "sso:admin";
    private String webauthnRpId = "login.sso.local";
    private String webauthnRpEntityName = "QTS Enterprise SSO";
    private String smtpHost = "sso-mailpit";
    private int smtpPort = 1025;
    private String smtpFrom = "no-reply@qtsgroup.vn";
    private boolean smtpSsl = false;
    private boolean smtpStarttls = false;
    private boolean smtpAuth = false;
    private String smtpUser = "";
    private String smtpPassword = "";

    public String getPortalBaseUrl() {
        return portalBaseUrl;
    }

    public void setPortalBaseUrl(String portalBaseUrl) {
        this.portalBaseUrl = portalBaseUrl;
    }

    public String getAdminApiAudience() {
        return adminApiAudience;
    }

    public void setAdminApiAudience(String adminApiAudience) {
        this.adminApiAudience = adminApiAudience;
    }

    public String getAdminApiScope() {
        return adminApiScope;
    }

    public void setAdminApiScope(String adminApiScope) {
        this.adminApiScope = adminApiScope;
    }

    public String getWebauthnRpId() {
        return webauthnRpId;
    }

    public void setWebauthnRpId(String webauthnRpId) {
        this.webauthnRpId = webauthnRpId;
    }

    public String getWebauthnRpEntityName() {
        return webauthnRpEntityName;
    }

    public void setWebauthnRpEntityName(String webauthnRpEntityName) {
        this.webauthnRpEntityName = webauthnRpEntityName;
    }

    public String getSmtpHost() {
        return smtpHost;
    }

    public void setSmtpHost(String smtpHost) {
        this.smtpHost = smtpHost;
    }

    public int getSmtpPort() {
        return smtpPort;
    }

    public void setSmtpPort(int smtpPort) {
        this.smtpPort = smtpPort;
    }

    public String getSmtpFrom() {
        return smtpFrom;
    }

    public void setSmtpFrom(String smtpFrom) {
        this.smtpFrom = smtpFrom;
    }

    public boolean isSmtpSsl() {
        return smtpSsl;
    }

    public void setSmtpSsl(boolean smtpSsl) {
        this.smtpSsl = smtpSsl;
    }

    public boolean isSmtpStarttls() {
        return smtpStarttls;
    }

    public void setSmtpStarttls(boolean smtpStarttls) {
        this.smtpStarttls = smtpStarttls;
    }

    public boolean isSmtpAuth() {
        return smtpAuth;
    }

    public void setSmtpAuth(boolean smtpAuth) {
        this.smtpAuth = smtpAuth;
    }

    public String getSmtpUser() {
        return smtpUser;
    }

    public void setSmtpUser(String smtpUser) {
        this.smtpUser = smtpUser;
    }

    public String getSmtpPassword() {
        return smtpPassword;
    }

    public void setSmtpPassword(String smtpPassword) {
        this.smtpPassword = smtpPassword;
    }
}
