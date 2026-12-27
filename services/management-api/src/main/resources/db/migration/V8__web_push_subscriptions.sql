-- Web Push Subscriptions for Real-Time Security & Approval Notifications
CREATE TABLE IF NOT EXISTS web_push_subscriptions (
    id UUID PRIMARY KEY,
    user_issuer VARCHAR(512) NOT NULL,
    user_subject VARCHAR(255) NOT NULL,
    tenant_id UUID,
    endpoint TEXT NOT NULL UNIQUE,
    p256dh VARCHAR(512) NOT NULL,
    auth_secret VARCHAR(255) NOT NULL,
    user_agent VARCHAR(512),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_used_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_web_push_user ON web_push_subscriptions (user_issuer, user_subject);
