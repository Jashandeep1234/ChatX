CREATE INDEX IF NOT EXISTS idx_attachments_orphans
    ON message_attachments (created_at)
    WHERE message_id IS NULL;
