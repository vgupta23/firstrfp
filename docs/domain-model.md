# Domain model

Schema from Flyway migrations `V1` to `V8` (`backend/src/main/resources/db/migration/`), and the state machines from the
`Action` enums and services. See also [architecture.md](architecture.md).

## Entity-relationship diagram

Only the columns that matter are listed. Hibernate runs with `ddl-auto: validate`; Flyway owns the schema.

```mermaid
erDiagram
  users {
    uuid id PK
    varchar keycloak_sub UK "Keycloak subject"
    varchar email
    timestamptz created_at
  }
  vendors {
    uuid id PK
    uuid user_id FK "nullable"
    varchar company_name
    varchar contact_email
    jsonb profile "addresses"
    varchar entity_type
    varchar tax_id_enc "AES-GCM"
    varchar tax_id_hash UK "HMAC"
    varchar tax_id_last4
    varchar status "REGISTERED DOCS_SUBMITTED QUALIFIED REJECTED EXPIRED"
    timestamptz qualified_until
    timestamptz expired_at
    timestamptz expiry_warning_sent_at
    timestamptz rejected_at
    text decision_note
  }
  vendor_owners {
    uuid id PK
    uuid vendor_id FK
    varchar name
    varchar title
    numeric ownership_percent "0 to 100"
  }
  vendor_documents {
    uuid id PK
    uuid vendor_id FK
    varchar doc_type "NDA CREDIT_CHECK OTHER"
    varchar file_name
    varchar storage_path
    timestamptz uploaded_at
  }
  question_bank {
    uuid id PK
    varchar category
    varchar title
    text_array tags
    jsonb question_json
    boolean active "soft delete"
    uuid created_by FK
  }
  rfis {
    uuid id PK
    varchar rfi_number UK "RFI-yyyy-nnnn"
    varchar title
    varchar status "DRAFT LEGAL_REVIEW APPROVED PUBLISHED CLOSED"
    jsonb survey_json "working copy"
    uuid created_by FK "owner SME"
    timestamptz close_at
    timestamptz published_at
    timestamptz closed_at
    text last_return_comment
    boolean purge_eligible
  }
  rfi_versions {
    uuid id PK
    uuid rfi_id FK
    int version_no "UK with rfi_id"
    jsonb survey_json "frozen at approval"
    uuid approved_by FK
    timestamptz approved_at
  }
  rfi_responses {
    uuid id PK
    uuid rfi_id FK
    uuid vendor_id FK "UK with rfi_id"
    uuid version_id FK
    jsonb draft_json
    jsonb submitted_json
    varchar status "DRAFT SUBMITTED WITHDRAWN"
    timestamptz submitted_at
    boolean purge_eligible
  }
  addenda {
    uuid id PK
    uuid rfi_id FK
    int number "UK with rfi_id"
    varchar title
    text body
    timestamptz new_close_at
    varchar status "DRAFT LEGAL_REVIEW PUBLISHED"
    uuid created_by FK
    uuid published_by FK
    text return_comment
  }
  clarifications {
    uuid id PK
    uuid rfi_id FK
    uuid asked_by_vendor_id FK
    text question_text "staff only"
    text public_question_text
    text answer_text
    varchar status "OPEN ANSWERED UNPUBLISHED"
    uuid answered_by FK
    uuid unpublished_by FK
  }
  attachments {
    uuid id PK
    varchar owner_type "RFI RESPONSE ADDENDUM"
    uuid owner_id "polymorphic, no FK"
    varchar original_name
    varchar storage_path "server-generated UUID name"
    bigint size_bytes
    uuid uploaded_by FK
  }
  reminder_log {
    uuid rfi_id PK
    uuid vendor_id PK
    varchar kind PK "3D or 1D"
    timestamptz sent_at
  }
  rfi_counter {
    int year PK
    int last
  }
  audit_log {
    uuid id PK
    bigint seq "identity, ordering"
    timestamptz at
    uuid actor_id "no FK, null for system"
    varchar action
    varchar entity_type
    varchar entity_id "no FK"
    jsonb detail
  }

  users ||--o| vendors : "account of"
  vendors ||--o{ vendor_owners : has
  vendors ||--o{ vendor_documents : uploads
  users ||--o{ rfis : "creates (owner)"
  users ||--o{ question_bank : creates
  rfis ||--o{ rfi_versions : "frozen versions"
  rfis ||--o{ rfi_responses : receives
  vendors ||--o{ rfi_responses : submits
  rfi_versions ||--o{ rfi_responses : "answered against"
  rfis ||--o{ addenda : amended-by
  rfis ||--o{ clarifications : has
  vendors ||--o{ clarifications : asks
  rfis ||--o{ reminder_log : reminded
  vendors ||--o{ reminder_log : reminded
  users ||--o{ attachments : uploads
  rfis ||--o{ attachments : "owner_type RFI"
  addenda ||--o{ attachments : "owner_type ADDENDUM"
```

*Static render: [er-diagram.png](diagrams/er-diagram.png)*

| Migration | Adds |
| --- | --- |
| V1 | `users`, `vendors`, `vendor_owners`, `vendor_documents`, `question_bank`, `rfis`, `rfi_versions`, `rfi_responses`, `audit_log`, `rfi_counter` |
| V2 | `reminder_log` (unique key makes each reminder once-only) |
| V3 | `attachments` (polymorphic owner: `RFI`, `RESPONSE`, `ADDENDUM`; for `RESPONSE`, `owner_id` is the RFI id and the owning vendor is the uploader) |
| V4 | `rfi_responses.draft_json` / `submitted_json` replace `answers` |
| V5 | `addenda` |
| V6 | `clarifications` |
| V7 | `vendors.expired_at`, `expiry_warning_sent_at`; backfill of `qualified_until` |
| V8 | `audit_log` append-only triggers; `vendors.rejected_at`; `purge_eligible` on `rfis` and `rfi_responses`; index for response attachments |

Notes: `rfis.survey_json` is the working copy; each approval freezes a copy in `rfi_versions`, and vendors only ever see
the latest frozen version. One response per vendor per RFI (`UNIQUE (rfi_id, vendor_id)`). `rfi_number` has the form
`RFI-<year>-<nnnn>` from `rfi_counter`. A QUALIFIED vendor with a null `qualified_until` never expires (only pre-V7 rows).

## RFI

```mermaid
stateDiagram-v2
  [*] --> DRAFT: SME creates (POST /api/rfis)
  DRAFT --> LEGAL_REVIEW: SME owner submits (needs at least 1 question)
  LEGAL_REVIEW --> APPROVED: Legal approves (freezes a new rfi_versions row)
  LEGAL_REVIEW --> DRAFT: Legal returns with comment (comment required)
  APPROVED --> LEGAL_REVIEW: owner SME or Legal edits survey or questions (REOPEN_ON_EDIT)
  APPROVED --> PUBLISHED: SME owner publishes (close_at must be in the future)
  PUBLISHED --> CLOSED: SME owner closes
  PUBLISHED --> CLOSED: deadline job at close_at (system actor)
  CLOSED --> [*]
  note right of DRAFT
    Editable by the owner SME or Legal.
    Deadline can be set while not PUBLISHED or CLOSED.
  end note
  note right of LEGAL_REVIEW
    Only Legal can edit here.
    Owner SME is blocked (409).
  end note
  note right of PUBLISHED
    Survey frozen. Deadline can only move later
    (extend, or an approved addendum).
  end note
```

*Static render: [rfi-lifecycle.png](diagrams/rfi-lifecycle.png)*

| Action | From | To | Who |
| --- | --- | --- | --- |
| SUBMIT | DRAFT | LEGAL_REVIEW | owner SME; survey needs at least one question |
| APPROVE | LEGAL_REVIEW | APPROVED | Legal; stores a new `rfi_versions` row |
| RETURN | LEGAL_REVIEW | DRAFT | Legal; comment required, stored in `last_return_comment` |
| PUBLISH | APPROVED | PUBLISHED | owner SME; `close_at` must be in the future |
| CLOSE | PUBLISHED | CLOSED | owner SME, or the deadline job |
| REOPEN_ON_EDIT | APPROVED | LEGAL_REVIEW | automatic when the owner SME or Legal edits the survey or adds bank questions |

Anything else is `409`. Editing (survey, questions) is allowed in DRAFT and APPROVED for the owner SME or Legal, in
LEGAL_REVIEW for Legal only, never in PUBLISHED or CLOSED.

## Vendor

```mermaid
stateDiagram-v2
  [*] --> REGISTERED: self-registration (async)
  REGISTERED --> DOCS_SUBMITTED: vendor uploads NDA and CREDIT_CHECK
  REJECTED --> DOCS_SUBMITTED: vendor uploads documents again
  EXPIRED --> DOCS_SUBMITTED: vendor uploads NDA and CREDIT_CHECK AFTER expired_at
  DOCS_SUBMITTED --> QUALIFIED: Legal qualifies
  REJECTED --> QUALIFIED: Legal qualifies
  QUALIFIED --> QUALIFIED: Legal qualifies again (renewal, new qualified_until)
  DOCS_SUBMITTED --> REJECTED: Legal rejects (note required)
  QUALIFIED --> REJECTED: Legal rejects (note required)
  REGISTERED --> QUALIFIED: Legal or Admin pre-vets
  DOCS_SUBMITTED --> QUALIFIED: Legal or Admin pre-vets
  REJECTED --> QUALIFIED: Legal or Admin pre-vets
  EXPIRED --> QUALIFIED: Legal or Admin pre-vets
  QUALIFIED --> EXPIRED: expiry job, or lazily on a document upload after qualified_until
```

*Static render: [state-vendor.png](diagrams/state-vendor.png)*

| Action | From | To | Trigger / role |
| --- | --- | --- | --- |
| DOCS_COMPLETE | REGISTERED, REJECTED, EXPIRED | DOCS_SUBMITTED | automatic when both an NDA and a CREDIT_CHECK document exist (for EXPIRED: both uploaded after `expired_at`) |
| QUALIFY | DOCS_SUBMITTED, REJECTED, QUALIFIED | QUALIFIED | Legal; sets `qualified_until` (default now + `rfi.vendor.qualification-months`, explicit date at most 5 years ahead) |
| REJECT | DOCS_SUBMITTED, QUALIFIED | REJECTED | Legal; note required; sets `rejected_at` |
| PREVET | any | QUALIFIED | Legal or Admin |
| EXPIRE | QUALIFIED | EXPIRED | `QualificationExpiryJob`, or lazily on a document upload after `qualified_until` |
| UPDATE_PROFILE | REGISTERED, DOCS_SUBMITTED, REJECTED | unchanged | vendor |

A vendor is "actively qualified" when status is QUALIFIED and `qualified_until` is null or in the future. While actively
qualified, NDA and CREDIT_CHECK uploads are refused (409); `OTHER` documents are allowed.

## Response

```mermaid
stateDiagram-v2
  [*] --> DRAFT: first save (PUT .../response)
  DRAFT --> DRAFT: save again
  DRAFT --> SUBMITTED: submit (required answers present, RFI open)
  SUBMITTED --> SUBMITTED: save edits (draft_json changes, submitted_json untouched)
  SUBMITTED --> SUBMITTED: submit again (re-stamps submitted_at)
  SUBMITTED --> WITHDRAWN: vendor withdraws (hidden from staff, no email)
  WITHDRAWN --> DRAFT: vendor saves again
  WITHDRAWN --> SUBMITTED: vendor submits again
  note right of SUBMITTED
    Staff always see submitted_json only.
    All vendor actions need an actively qualified vendor
    and an RFI that is PUBLISHED before close_at.
  end note
```

*Static render: [state-response.png](diagrams/state-response.png)*

Rules: save and submit need an actively qualified vendor and an RFI that is PUBLISHED with `close_at` in the future
(`409` once closed or past the deadline). Submit requires every unconditionally required question answered. Withdraw is
only valid from SUBMITTED. A response is frozen to the RFI version that was current when the first draft was saved.

## Addendum

```mermaid
stateDiagram-v2
  [*] --> DRAFT: owner SME creates (RFI must be PUBLISHED)
  DRAFT --> DRAFT: edit, attach, delete files
  DRAFT --> LEGAL_REVIEW: owner SME submits
  LEGAL_REVIEW --> PUBLISHED: Legal approves (applies new_close_at if set)
  LEGAL_REVIEW --> DRAFT: Legal returns with comment
  DRAFT --> [*]: owner SME deletes
  PUBLISHED --> [*]
```

*Static render: [state-addendum.png](diagrams/state-addendum.png)*

Addenda exist only for a PUBLISHED RFI (`409` otherwise) and are numbered per RFI under the RFI row lock. Edit, delete
and attaching files are only possible in DRAFT. On approval an optional `new_close_at` is applied through the same
extension rule as `POST /api/rfis/{id}/extend` (strictly later than the current deadline and in the future, else `409`).

## Clarification

```mermaid
stateDiagram-v2
  [*] --> OPEN: qualified vendor asks (RFI PUBLISHED, before deadline)
  OPEN --> ANSWERED: owner SME answers with anonymised question text
  ANSWERED --> ANSWERED: owner SME edits the published answer
  ANSWERED --> UNPUBLISHED: Legal unpublishes (reason required)
  UNPUBLISHED --> ANSWERED: owner SME answers again (vendors emailed again)
```

*Static render: [state-clarification.png](diagrams/state-clarification.png)*

`ANSWER` is accepted from OPEN, ANSWERED (edit) and UNPUBLISHED (re-publish). Vendors are emailed only for a first
publication (first answer, or re-answer after unpublish), not for edits. Vendors see their own question's status as
`PENDING`, `ANSWERED` or `WITHDRAWN_BY_STAFF`.
