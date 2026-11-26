-- 1. audit_log is append-only: rows can be inserted, never changed, removed or truncated (also not by the application
--    role). A database superuser/owner can still disable these triggers; production should run the application with a
--    non-owner role (see README).
CREATE FUNCTION audit_log_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only' USING ERRCODE = 'integrity_constraint_violation';
END
$$;

CREATE TRIGGER audit_log_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();

CREATE TRIGGER audit_log_no_truncate
    BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit_log_append_only();

-- 2. Retention. rejected_at is when the vendor was last rejected (set by the REJECT transition); existing REJECTED rows
--    are backfilled with updated_at, the closest thing to a rejection timestamp that exists.
ALTER TABLE vendors ADD COLUMN rejected_at timestamptz;
UPDATE vendors SET rejected_at = updated_at WHERE status = 'REJECTED' AND rejected_at IS NULL;
CREATE INDEX idx_vendors_rejected_at ON vendors (rejected_at) WHERE status = 'REJECTED';

-- Closed RFIs (and their responses) past the retention period are only flagged, never deleted automatically.
ALTER TABLE rfis ADD COLUMN purge_eligible boolean NOT NULL DEFAULT false;
ALTER TABLE rfi_responses ADD COLUMN purge_eligible boolean NOT NULL DEFAULT false;

CREATE INDEX attachments_response_created_idx ON attachments (created_at) WHERE owner_type = 'RESPONSE';
