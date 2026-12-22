package vn.company.sso.management.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "sso.governance")
public class GovernanceProperties {

    private boolean autoApproveEnabled = false;
    private int stepUpMaxAgeSeconds = 900;
    private int approvalTtlHours = 24;

    public boolean isAutoApproveEnabled() {
        return autoApproveEnabled;
    }

    public void setAutoApproveEnabled(boolean autoApproveEnabled) {
        this.autoApproveEnabled = autoApproveEnabled;
    }

    public int getStepUpMaxAgeSeconds() {
        return stepUpMaxAgeSeconds;
    }

    public void setStepUpMaxAgeSeconds(int stepUpMaxAgeSeconds) {
        this.stepUpMaxAgeSeconds = stepUpMaxAgeSeconds;
    }

    public int getApprovalTtlHours() {
        return approvalTtlHours;
    }

    public void setApprovalTtlHours(int approvalTtlHours) {
        this.approvalTtlHours = approvalTtlHours;
    }
}
