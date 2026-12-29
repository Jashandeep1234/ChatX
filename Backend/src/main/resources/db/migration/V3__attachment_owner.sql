ALTER TABLE message_attachments
    ADD COLUMN uploaded_by UUID REFERENCES users(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_attachments_uploader ON message_attachments(uploaded_by);
