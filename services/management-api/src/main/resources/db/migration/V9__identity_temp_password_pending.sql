ALTER TABLE identity_records
    ADD COLUMN IF NOT EXISTS temp_password_pending BOOLEAN NOT NULL DEFAULT FALSE;
