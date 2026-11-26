-- Draft / submit / withdraw lifecycle for vendor responses.
-- Every row that exists before this migration was written by the single-save flow and was visible to staff, so its
-- answers become BOTH the draft and the submitted version and its status stays what it was (SUBMITTED).
ALTER TABLE rfi_responses ADD COLUMN draft_json jsonb;
ALTER TABLE rfi_responses ADD COLUMN submitted_json jsonb;

UPDATE rfi_responses SET draft_json = answers;
UPDATE rfi_responses SET submitted_json = answers, submitted_at = COALESCE(submitted_at, updated_at)
    WHERE status = 'SUBMITTED';

ALTER TABLE rfi_responses DROP COLUMN answers;
