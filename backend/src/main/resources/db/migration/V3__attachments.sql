-- Files attached to an RFI, a vendor's response or an addendum. owner_id is polymorphic (no FK); for RESPONSE it is the
-- RFI id and the owning vendor is the uploader. Stored names are server-generated UUIDs under storage_path.
CREATE TABLE attachments (
    id            uuid PRIMARY KEY,
    owner_type    varchar(16)  NOT NULL CHECK (owner_type IN ('RFI','RESPONSE','ADDENDUM')),
    owner_id      uuid         NOT NULL,
    original_name varchar(255) NOT NULL,
    storage_path  varchar(512) NOT NULL,
    content_type  varchar(128) NOT NULL,
    size_bytes    bigint       NOT NULL CHECK (size_bytes > 0),
    uploaded_by   uuid         NOT NULL REFERENCES users (id),
    created_at    timestamptz  NOT NULL
);
CREATE INDEX attachments_owner_idx ON attachments (owner_type, owner_id);
