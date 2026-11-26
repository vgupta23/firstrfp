-- Qualification expiry. qualified_until already exists (V1); a QUALIFIED vendor with a NULL qualified_until never
-- expires (only rows qualified before this migration can have that: every new qualification sets the date).
ALTER TABLE vendors ADD COLUMN expired_at timestamptz;
ALTER TABLE vendors ADD COLUMN expiry_warning_sent_at timestamptz;

-- Existing QUALIFIED vendors get 12 months from their last status change (updated_at is the closest thing to a
-- qualification timestamp that exists).
UPDATE vendors SET qualified_until = updated_at + interval '12 months'
 WHERE status = 'QUALIFIED' AND qualified_until IS NULL;

CREATE INDEX idx_vendors_qualified_until ON vendors (qualified_until) WHERE status = 'QUALIFIED';
