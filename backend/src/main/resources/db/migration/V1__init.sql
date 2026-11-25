CREATE TABLE users (
    id           uuid PRIMARY KEY,
    keycloak_sub varchar(255) NOT NULL UNIQUE,
    email        varchar(320),
    created_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE vendors (
    id             uuid PRIMARY KEY,
    user_id        uuid REFERENCES users (id),
    company_name   varchar(255) NOT NULL,
    contact_email  varchar(320) NOT NULL,
    -- addresses (registeredAddress, mailingAddress) live here as JSON
    profile        jsonb NOT NULL DEFAULT '{}'::jsonb,
    dba            varchar(255),
    entity_type    varchar(32),
    tax_id_enc     varchar(512),
    tax_id_hash    varchar(64) UNIQUE,
    tax_id_last4   varchar(4),
    duns           varchar(16),
    year_established integer,
    employee_range varchar(32),
    naics          varchar(16),
    website        varchar(255),
    ca_first_name  varchar(100),
    ca_last_name   varchar(100),
    ca_title       varchar(100),
    ca_phone       varchar(32),
    status         varchar(32) NOT NULL DEFAULT 'REGISTERED'
        CHECK (status IN ('REGISTERED','DOCS_SUBMITTED','QUALIFIED','REJECTED','EXPIRED')),
    qualified_until timestamptz,
    decision_note  text,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE vendor_owners (
    id                uuid PRIMARY KEY,
    vendor_id         uuid NOT NULL REFERENCES vendors (id),
    name              varchar(255) NOT NULL,
    title             varchar(100) NOT NULL,
    ownership_percent numeric(5,2) NOT NULL CHECK (ownership_percent >= 0 AND ownership_percent <= 100)
);

CREATE TABLE vendor_documents (
    id           uuid PRIMARY KEY,
    vendor_id    uuid NOT NULL REFERENCES vendors (id),
    doc_type     varchar(64) NOT NULL,
    file_name    varchar(255) NOT NULL,
    storage_path varchar(1024) NOT NULL,
    content_type varchar(255),
    size_bytes   bigint,
    uploaded_at  timestamptz NOT NULL DEFAULT now(),
    CHECK (doc_type IN ('NDA','CREDIT_CHECK','OTHER'))
);
CREATE INDEX idx_vendor_documents_vendor ON vendor_documents (vendor_id, doc_type, uploaded_at DESC);

CREATE TABLE question_bank (
    id         uuid PRIMARY KEY,
    category   varchar(128),
    title      varchar(512) NOT NULL,
    tags       text[] NOT NULL DEFAULT '{}',
    question_json jsonb NOT NULL,
    active     boolean NOT NULL DEFAULT true,
    created_by uuid REFERENCES users (id),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE rfis (
    id          uuid PRIMARY KEY,
    rfi_number  varchar(32) NOT NULL UNIQUE,
    title       varchar(512) NOT NULL,
    status      varchar(32) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT','LEGAL_REVIEW','APPROVED','PUBLISHED','CLOSED')),
    description text,
    created_by  uuid NOT NULL REFERENCES users (id),
    survey_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    close_at    timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    closed_at   timestamptz,
    last_return_comment text
);

CREATE TABLE rfi_versions (
    id         uuid PRIMARY KEY,
    rfi_id     uuid NOT NULL REFERENCES rfis (id),
    version_no integer NOT NULL,
    survey_json jsonb NOT NULL,
    approved_by uuid NOT NULL REFERENCES users (id),
    approved_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (rfi_id, version_no)
);

CREATE TABLE rfi_responses (
    id           uuid PRIMARY KEY,
    rfi_id       uuid NOT NULL REFERENCES rfis (id),
    vendor_id    uuid NOT NULL REFERENCES vendors (id),
    version_id   uuid REFERENCES rfi_versions (id),
    answers      jsonb NOT NULL DEFAULT '{}'::jsonb,
    status       varchar(32) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT','SUBMITTED','WITHDRAWN')),
    submitted_at timestamptz,
    updated_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (rfi_id, vendor_id)
);

CREATE TABLE audit_log (
    id          uuid PRIMARY KEY,
    seq         bigint GENERATED ALWAYS AS IDENTITY,
    at          timestamptz NOT NULL DEFAULT now(),
    actor_id    uuid,
    action      varchar(64) NOT NULL,
    entity_type varchar(64) NOT NULL,
    entity_id   varchar(64),
    detail      jsonb
);
CREATE INDEX audit_log_entity_idx ON audit_log (entity_type, entity_id);

CREATE TABLE rfi_counter (
    year     integer PRIMARY KEY,
    last     integer NOT NULL DEFAULT 0
);
