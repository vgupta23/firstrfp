-- Vendor clarification Q&A. The original question (and its asker) is staff-only; vendors only ever see the
-- anonymised public_question_text and answer_text of ANSWERED items, plus their own original question.
CREATE TABLE clarifications (
    id                   uuid PRIMARY KEY,
    rfi_id               uuid        NOT NULL REFERENCES rfis (id),
    asked_by_vendor_id   uuid        NOT NULL REFERENCES vendors (id),
    question_text        text        NOT NULL CHECK (char_length(question_text) <= 2000),
    public_question_text text CHECK (char_length(public_question_text) <= 2000),
    answer_text          text CHECK (char_length(answer_text) <= 10000),
    status               varchar(16) NOT NULL CHECK (status IN ('OPEN','ANSWERED','UNPUBLISHED')),
    asked_at             timestamptz NOT NULL,
    answered_at          timestamptz,
    last_edited_at       timestamptz,
    answered_by          uuid REFERENCES users (id),
    unpublished_at       timestamptz,
    unpublished_by       uuid REFERENCES users (id)
);
CREATE INDEX clarifications_rfi_status_idx ON clarifications (rfi_id, status);
