package vn.company.sso.management.security;

/**
 * Classification of privileged admin operations requiring Step-Up MFA verification
 * (RFC 9470 §6.1: per-operation acr/LoA requirement and auth_time freshness window).
 */
public enum StepUpOperation {
    APPROVAL_DECISION,
    SECRET_HANDOFF,
    POLICY_CHANGE,
    SENSITIVE_ADMIN_MUTATION
}
