-- Enterprise Risk-Based MFA Policy per Tenant (default: RISK_BASED)
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS mfa_policy VARCHAR(32) NOT NULL DEFAULT 'RISK_BASED';
