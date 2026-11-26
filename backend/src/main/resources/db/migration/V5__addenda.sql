-- Addenda: plain-text amendments to a PUBLISHED RFI. They never change the RFI's questions; an approved addendum may
-- move the response deadline later. "number" is sequential per RFI and assigned under the RFI row lock.
CREATE TABLE addenda (
    id             uuid PRIMARY KEY,
    rfi_id         uuid         NOT NULL REFERENCES rfis (id),
    number         integer      NOT NULL CHECK (number > 0),
    title          varchar(200) NOT NULL,
    body           text         NOT NULL CHECK (char_length(body) <= 20000),
    new_close_at   timestamptz,
    status         varchar(16)  NOT NULL CHECK (status IN ('DRAFT','LEGAL_REVIEW','PUBLISHED')),
    created_by     uuid         NOT NULL REFERENCES users (id),
    return_comment text,
    created_at     timestamptz  NOT NULL,
    submitted_at   timestamptz,
    published_at   timestamptz,
    published_by   uuid REFERENCES users (id),
    UNIQUE (rfi_id, number)
);
