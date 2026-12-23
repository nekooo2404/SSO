CREATE INDEX IF NOT EXISTS idx_event_deliveries_status_created
    ON event_deliveries (status, created_at);
