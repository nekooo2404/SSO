package vn.company.sso.management.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

@ConfigurationProperties(prefix = "sso.governance")
public class GovernanceProperties {

    public static final String DEFAULT_LOA1_ACR = "urn:qts:loa:1";
    public static final String DEFAULT_LOA2_ACR = "urn:qts:loa:2";

    private boolean autoApproveEnabled = false;
    private int stepUpMaxAgeSeconds = 900;
    private int stepUpSecretHandoffMaxAgeSeconds = 300;
    private int stepUpPolicyChangeMaxAgeSeconds = 300;
    private boolean stepUpEnforceAcr = true;
    private String stepUpRequiredAcr = DEFAULT_LOA2_ACR;
    private int approvalTtlHours = 24;
    private Map<String, Integer> acrLoaMap = defaultAcrLoaMap();

    private static Map<String, Integer> defaultAcrLoaMap() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put(DEFAULT_LOA1_ACR, 1);
        map.put(DEFAULT_LOA2_ACR, 2);
        // Unmapped legacy Keycloak single-level numeric ACR is strictly LoA 1 (password-only), never MFA
        map.put("1", 1);
        return map;
    }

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

    public int getStepUpSecretHandoffMaxAgeSeconds() {
        return stepUpSecretHandoffMaxAgeSeconds;
    }

    public void setStepUpSecretHandoffMaxAgeSeconds(int stepUpSecretHandoffMaxAgeSeconds) {
        this.stepUpSecretHandoffMaxAgeSeconds = stepUpSecretHandoffMaxAgeSeconds;
    }

    public int getStepUpPolicyChangeMaxAgeSeconds() {
        return stepUpPolicyChangeMaxAgeSeconds;
    }

    public void setStepUpPolicyChangeMaxAgeSeconds(int stepUpPolicyChangeMaxAgeSeconds) {
        this.stepUpPolicyChangeMaxAgeSeconds = stepUpPolicyChangeMaxAgeSeconds;
    }

    public boolean isStepUpEnforceAcr() {
        return stepUpEnforceAcr;
    }

    public void setStepUpEnforceAcr(boolean stepUpEnforceAcr) {
        this.stepUpEnforceAcr = stepUpEnforceAcr;
    }

    public String getStepUpRequiredAcr() {
        return stepUpRequiredAcr;
    }

    public void setStepUpRequiredAcr(String stepUpRequiredAcr) {
        this.stepUpRequiredAcr = (stepUpRequiredAcr != null && !stepUpRequiredAcr.isBlank())
                ? stepUpRequiredAcr.trim()
                : DEFAULT_LOA2_ACR;
    }

    public int getApprovalTtlHours() {
        return approvalTtlHours;
    }

    public void setApprovalTtlHours(int approvalTtlHours) {
        this.approvalTtlHours = approvalTtlHours;
    }

    public Map<String, Integer> getAcrLoaMap() {
        return acrLoaMap;
    }

    public void setAcrLoaMap(Map<String, Integer> acrLoaMap) {
        this.acrLoaMap = (acrLoaMap != null && !acrLoaMap.isEmpty())
                ? new LinkedHashMap<>(acrLoaMap)
                : defaultAcrLoaMap();
    }

    public int resolveLoa(String acr) {
        if (acr == null || acr.isBlank()) {
            return 0;
        }
        Integer level = acrLoaMap.get(acr.trim());
        return level != null ? level : 0;
    }
}
