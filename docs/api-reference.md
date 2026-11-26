# API reference

All endpoints are served by the Spring Boot backend and, in the container deployment, reached through nginx at
`/api/` on the app origin (the backend port itself is not published). 66 mappings are documented here (65 under
`/api` plus the actuator health probe). See [roles-and-permissions.md](roles-and-permissions.md) for the rules behind
the role columns and [domain-model.md](domain-model.md) for the state machines.

## Conventions

- **Authentication:** `Authorization: Bearer <access token>` from Keycloak realm `rfi`. Only tokens whose `azp` is in
  `rfi.security.allowed-azp` are accepted. Missing/invalid token: `401`. Wrong role: `403`.
- **Roles:** SME, Legal, Admin, Vendor. "Owner" means the SME who created the RFI. "Qualified" means an actively
  qualified vendor; for unqualified vendors qualified-only endpoints answer `404`.
- **Content types:** JSON unless noted; uploads are `multipart/form-data` (25 MB parser cap; stricter per-endpoint limits).
  Free-form JSON passed as a string field (`surveyJson`, `answersJson`, `questionJson`) is parsed strictly (no duplicate
  keys, no trailing tokens, bounded size and depth).
- **Error body:** errors raised by the services use `{"status":404,"error":"Not Found","message":"RFI not found","path":"/api/..."}`
  with fixed, curated messages. Unreadable bodies give a `400` with an empty message, except a body containing U+0000,
  which gets `"... NUL character ..."`. The public registration endpoint has its own bodies (below). Role denials
  (`@PreAuthorize`) and `401` come from Spring Security and carry no curated message.
- **NUL rejection:** any query/form parameter, JSON string or JSON key containing U+0000 (or `%00`) is rejected with `400`.
- **Status codes used:** `400` validation or business-input error, `401` not authenticated, `403` role or ownership,
  `404` not found or hidden, `409` wrong state or conflict, `429` rate limited, `502` identity provider unavailable
  (admin endpoints), `503` virus scanner or registration queue unavailable.
- Ids are UUIDs. Times are ISO-8601 instants (UTC).

## Index

| # | Area |
| --- | --- |
| 1 | [Auth / me](#1-auth--me) |
| 2 | [Public registration](#2-public-registration) |
| 3 | [RFIs](#3-rfis) |
| 4 | [Workflow actions](#4-workflow-actions) |
| 5 | [Question bank](#5-question-bank) |
| 6 | [Vendor portal: RFIs, profile, documents](#6-vendor-portal) |
| 7 | [Responses](#7-responses) |
| 8 | [Vendor vetting (staff)](#8-vendor-vetting-staff) |
| 9 | [Attachments](#9-attachments) |
| 10 | [Addenda](#10-addenda) |
| 11 | [Clarifications](#11-clarifications) |
| 12 | [Admin users](#12-admin-users) |
| 13 | [Export](#13-export) |
| 14 | [Actuator](#14-actuator) |

## 1. Auth / me

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/me` | any authenticated | - | `{userId, email, roles[]}` | Creates or updates the local user row; roles from the token. |

## 2. Public registration

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| POST | `/api/public/vendor-registration` | public | `{legalName, dba?, entityType (LLC, CORPORATION, PARTNERSHIP, SOLE_PROPRIETOR, OTHER), taxId (5-20 chars), duns?, yearEstablished?, employeeRange?, naics?, website?, registeredAddress{line1,line2?,city,state,postalCode,country}, mailingAddress?, owners[1..10]{name,title,ownershipPercent 0-100, total <= 100}, competentAuthority{firstName,lastName,title,phone,email}}` | `202 {"message": ...}` constant | `400 {"error":"validation_failed","fields":[...]}` or `{"error":"malformed_request"}`; `429 {"error":"too_many_requests"}` + `Retry-After` (5 per hour per IP); `503` when the work queue is full. Same 202 whether the email or tax ID already exists. |

## 3. RFIs

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/rfis?scope=active\|history` | SME, Legal, Admin | - | `RfiResponse[]` | `active` = all but CLOSED (default), `history` = CLOSED; other value `400`. |
| POST | `/api/rfis` | SME | `{title (<=512), description? (<=10000), closeAt?}` | `201 RfiResponse` | Assigns `RFI-<year>-<nnnn>`; status DRAFT. |
| GET | `/api/rfis/{id}` | SME, Legal, Admin | - | `RfiResponse {id, rfiNumber, title, description, status, createdBy, surveyJson, createdAt, closeAt, lastReturnComment}` | `404` unknown. |
| GET | `/api/rfis/{id}/history` | SME, Legal, Admin | - | `[{seq, at, actorId, action, detail}]` | Audit entries, oldest first. |
| GET | `/api/rfis/{id}/versions` | SME, Legal, Admin | - | `[{id, versionNo, approvedAt, surveyJson}]` | Frozen versions. |
| PUT | `/api/rfis/{id}/survey` | owner SME, Legal | `{surveyJson}` (JSON object string, <= 1 MB) | `RfiResponse` | `400` invalid JSON or duplicate question names; `403` not owner/Legal; `409` status PUBLISHED/CLOSED, or LEGAL_REVIEW for the owner. An APPROVED RFI returns to LEGAL_REVIEW. |
| POST | `/api/rfis/{id}/questions` | owner SME, Legal | `{bankItemIds[1..200]}` | `RfiResponse` | Copies bank questions into the survey; `404` unknown/inactive bank item; same status rules as survey edit. |
| POST | `/api/rfis/{id}/promote-question` | owner SME, Legal | `{questionName, category? (<=128), tags?[<=64]}` | `201 QuestionResponse` | Copies a survey question into the bank; `404` question not in RFI. |
| PUT | `/api/rfis/{id}/deadline` | owner SME, Legal | `{closeAt}` | `RfiResponse` | `400` not in future; `409` for PUBLISHED or CLOSED (use extend). |

## 4. Workflow actions

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| POST | `/api/rfis/{id}/submit` | owner SME | - | `RfiResponse` | DRAFT to LEGAL_REVIEW; `400` survey has no question; `409` wrong state. Emails Legal. |
| POST | `/api/rfis/{id}/approve` | Legal | - | `RfiResponse` | LEGAL_REVIEW to APPROVED, new frozen version. Emails the creator. |
| POST | `/api/rfis/{id}/return` | Legal | `{comment}` (required, <= 4000) | `RfiResponse` | LEGAL_REVIEW to DRAFT; `400` blank comment. Emails the creator. |
| POST | `/api/rfis/{id}/publish` | owner SME | - | `RfiResponse` | APPROVED to PUBLISHED; `400` no future deadline. Emails qualified vendors. |
| POST | `/api/rfis/{id}/extend` | owner SME | `{closeAt}` | `RfiResponse` | PUBLISHED only (`409` otherwise); `400` not in the future or not later than current. Clears reminder log. |
| POST | `/api/rfis/{id}/close` | owner SME | - | `RfiResponse` | PUBLISHED to CLOSED. Emails vendors who submitted. |

## 5. Question bank

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/bank?category=&q=` | SME, Legal, Admin | - | `[{id, category, tags[], questionJson, active, createdBy}]` | Only active items. |
| POST | `/api/bank` | SME, Legal, Admin | `{category?, tags?, questionJson}` | `201 QuestionResponse` | `questionJson` must be an object (<= 64 KB) with non-empty `name` and `type`. |
| PUT | `/api/bank/{id}` | Legal, Admin | same | `QuestionResponse` | `404` unknown or inactive. |
| DELETE | `/api/bank/{id}` | Legal, Admin | - | `204` | Soft delete (`active=false`); existing RFIs keep their copy. |

## 6. Vendor portal

Profile and document endpoints need only `vendor_role`; the RFI endpoints need a qualified vendor.

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/vendor/profile` | Vendor | - | `VendorResponse {id, legalName, dba, contactEmail, entityType, taxIdLast4, duns, yearEstablished, employeeRange, naics, website, addresses, owners[], competentAuthority, status, decisionNote, documents[], qualifiedUntil, expiredAt}` | Never contains the full tax ID. |
| PUT | `/api/vendor/profile` | Vendor | profile fields as in registration, without tax ID and email | `VendorResponse` | `409` when QUALIFIED or EXPIRED. |
| POST | `/api/vendor/documents` | Vendor | multipart `type` (NDA, CREDIT_CHECK, OTHER) + `file` (PDF, PNG, JPG, <= 10 MB) | `201 {id, docType, fileName, contentType, sizeBytes, uploadedAt, current}` | `400` type/size/signature mismatch or malware; `503` scanner down; `409` NDA/CREDIT_CHECK while actively qualified. May move the vendor to DOCS_SUBMITTED. |
| GET | `/api/vendor/documents/{docId}` | Vendor | - | file (attachment, nosniff) | Own documents only; else `404`. |
| GET | `/api/vendor/rfis` | Vendor (qualified) | - | `[{id, rfiNumber, title, description, surveyJson, closeAt, status}]` | PUBLISHED RFIs, latest frozen survey; empty list if not qualified. |
| GET | `/api/vendor/rfis/{id}` | Vendor (qualified) | - | same object | `404` if not PUBLISHED or not qualified. |

## 7. Responses

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| PUT | `/api/vendor/rfis/{id}/response` | Vendor (qualified) | `{answersJson}` (<= 1 MB) | `OwnResponse {id, rfiId, versionId, draftJson, submittedJson, status, submittedAt, updatedAt, hasUnsubmittedChanges}` | Saves the draft. `409` RFI closed or deadline passed; `400` file answers not pointing at own `attachment:<uuid>` uploads. |
| POST | `/api/vendor/rfis/{id}/response/submit` | Vendor (qualified) | optional `{answersJson}` | `OwnResponse` | `400` required questions missing or nothing to submit. Confirmation email; first submission also emails the creator. |
| POST | `/api/vendor/rfis/{id}/response/withdraw` | Vendor (qualified) | - | `OwnResponse` | `409` unless SUBMITTED; `404` no response. |
| GET | `/api/vendor/rfis/{id}/response` | Vendor (qualified) | - | `OwnResponse` | `404` none. |
| GET | `/api/vendor/responses` | Vendor | - | `[{rfiId, rfiNumber, title, rfiStatus, status, submittedAt, updatedAt}]` | Dashboard; any vendor status. |
| GET | `/api/vendor/responses/{rfiId}` | Vendor | - | `{rfiId, rfiNumber, title, rfiStatus, closeAt, versionId, versionNo, surveyJson, answersJson, status, submittedAt, updatedAt}` | Own response with the frozen survey it answered. |
| GET | `/api/rfis/{id}/responses` | SME, Legal, Admin | - | `[{id, rfiId, vendorId, vendorName, versionId, submittedJson, submittedAt, updatedAt}]` | SUBMITTED responses only, submitted version only. |

## 8. Vendor vetting (staff)

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/vendors?status=` | Legal, Admin | - | `[{id, legalName, contactEmail, status, decisionNote, taxIdLast4, createdAt, updatedAt, qualifiedUntil, expiredAt}]` | `status` one of REGISTERED, DOCS_SUBMITTED, QUALIFIED, REJECTED, EXPIRED. |
| GET | `/api/vendors/{id}` | Legal, Admin | - | `VendorResponse` | `404` unknown. |
| GET | `/api/vendors/{id}/documents/{docId}` | Legal, Admin | - | file | `404`. |
| POST | `/api/vendors/{id}/qualify` | Legal | optional `{note?, qualifiedUntil?}` | `VendorResponse` | From DOCS_SUBMITTED, REJECTED, QUALIFIED else `409`; `400` date not in future or > 5 years. Emails the vendor only when the status actually changes (no email for a renewal of an already QUALIFIED vendor). |
| POST | `/api/vendors/{id}/reject` | Legal | `{note}` (required) | `VendorResponse` | From DOCS_SUBMITTED or QUALIFIED else `409`. Emails the vendor. |
| POST | `/api/vendors/{id}/prevet` | Legal, Admin | optional `{qualifiedUntil?}` | `VendorResponse` | Any state to QUALIFIED. Only `qualifiedUntil` is read; a `note` is not accepted or stored. |

## 9. Attachments

Every upload: type/size/signature checks, then ClamAV (`400` malware, `503` scanner unavailable). Allowed types: PDF,
DOC, DOCX, XLS, XLSX, CSV, PNG, JPG, at most 25 MB. Downloads return `Content-Disposition: attachment` and `nosniff`.

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| POST | `/api/rfis/{id}/attachments` | owner SME, Legal | multipart `file` | `201 {id, name, size, contentType, createdAt}` | RFI in DRAFT or LEGAL_REVIEW (else `409`); max 20 per RFI. |
| DELETE | `/api/rfis/{id}/attachments/{attId}` | owner SME, Legal | - | `204` | Same state rule. |
| GET | `/api/rfis/{id}/attachments` | SME, Legal, Admin, Vendor | - | `AttachmentResponse[]` | Vendor: qualified and RFI PUBLISHED (or CLOSED and responded); else `404`. |
| GET | `/api/attachments/{id}` | SME, Legal, Admin, Vendor | - | file | `404` (never 403) when not visible. Response files: the uploader, or staff when a submitted answer references the file. |
| POST | `/api/addenda/{id}/attachments` | owner SME | multipart `file` | `201 AttachmentResponse` | Addendum in DRAFT only; max 10. |
| DELETE | `/api/addenda/{id}/attachments/{attId}` | owner SME | - | `204` | Addendum in DRAFT only. |
| POST | `/api/vendor/rfis/{id}/response/attachments` | Vendor (qualified) | multipart `file` | `201 {fileId, name, size, contentType}` | RFI open; max 10 files and 50 MB per response; reference the file in answers as `attachment:<fileId>`. |
| DELETE | `/api/vendor/rfis/{id}/response/attachments/{fileId}` | Vendor (qualified) | - | `204` | `409` while the saved draft or submitted answers still reference it. |

## 10. Addenda

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| POST | `/api/rfis/{id}/addenda` | owner SME | `{title (<=200), body (<=20000, plain text), newCloseAt?}` | `201 AddendumResponse {id, rfiId, number, title, body, newCloseAt, status, createdBy, returnComment, createdAt, submittedAt, publishedAt, publishedBy, attachments[]}` | `409` RFI not PUBLISHED; `400` deadline not later than current. |
| GET | `/api/rfis/{id}/addenda` | SME, Legal, Admin, Vendor | - | staff: `AddendumResponse[]`; vendor: `[{number, title, body, newCloseAt, publishedAt, attachments[]}]` | Vendor sees PUBLISHED only and must be qualified, else `404`. |
| PUT | `/api/addenda/{id}` | owner SME | same as create | `AddendumResponse` | DRAFT only (`409`). |
| POST | `/api/addenda/{id}/submit` | owner SME | - | `AddendumResponse` | DRAFT to LEGAL_REVIEW; emails Legal. |
| POST | `/api/addenda/{id}/approve` | Legal | - | `AddendumResponse` | To PUBLISHED; applies `newCloseAt`; emails all qualified vendors and the creator; `409` if the deadline rule fails now. |
| POST | `/api/addenda/{id}/return` | Legal | `{comment}` (required) | `AddendumResponse` | LEGAL_REVIEW to DRAFT; emails the creator. |
| DELETE | `/api/addenda/{id}` | owner SME | - | `204` | DRAFT only; its files are removed. |

## 11. Clarifications

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| POST | `/api/vendor/rfis/{id}/clarifications` | Vendor (qualified) | `{question}` (<= 2000, plain text) | `201 {questionText, status, askedAt}` | `409` RFI not open or 20 questions reached; `429` more than 5 per minute. Emails the creator. |
| GET | `/api/vendor/rfis/{id}/clarifications` | Vendor (qualified) | - | `{published[{publicQuestionText, answerText, answeredAt}], mine[{questionText, status, askedAt}]}` | `mine.status` is PENDING, ANSWERED or WITHDRAWN_BY_STAFF. |
| GET | `/api/rfis/{id}/clarifications` | SME, Legal, Admin | - | `[{id, rfiId, askedByVendorId, askedByVendorLegalName, questionText, publicQuestionText, answerText, status, askedAt, answeredAt, lastEditedAt, answeredBy, unpublishedAt, unpublishedBy}]` | Includes the asker. |
| POST | `/api/clarifications/{id}/answer` | owner SME | `{publicQuestionText (<=2000), answerText (<=10000)}` | staff view | RFI must be PUBLISHED or CLOSED (`409`). First publication emails all qualified vendors. |
| POST | `/api/clarifications/{id}/unpublish` | Legal | `{reason}` (<= 1000) | staff view | ANSWERED only (`409`); also `409` when the RFI is not PUBLISHED or CLOSED. |

## 12. Admin users

Internal users (holding `sme_role`, `legal_role` or `admin_role`, never `vendor_role`) managed through Keycloak.
`URL rule: /api/admin/**` requires `ADMIN_ROLE`.

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/admin/users?first=0&max=50` | Admin | - | `[{id, email, firstName, lastName, enabled, roles[]}]` | `max` 1-100 else `400`. |
| POST | `/api/admin/users` | Admin | `{email, firstName, lastName, role}` | `201 KeycloakUserSummary` | Creates the user with VERIFY_EMAIL, UPDATE_PASSWORD, CONFIGURE_TOTP pending and emails a link; `409` email exists; `502` Keycloak or email failure (user rolled back). |
| PUT | `/api/admin/users/{id}/roles` | Admin | `{roles[1..3]}` among the three internal roles | `KeycloakUserSummary` | `{id}` must be a UUID (`400`); `404` unknown user or a vendor-role user; `409` own admin role or last admin; ends the user's sessions when the internal role set changes. |
| PUT | `/api/admin/users/{id}/enabled` | Admin | `{enabled}` | `KeycloakUserSummary` | `404` unknown user or a vendor-role user; `409` self-disable or last admin; disabling ends sessions. |

## 13. Export

| Method | Path | Roles | Request | Response | Notes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/rfis/{id}/responses/export?format=csv\|xlsx` | SME, Legal, Admin | - | file download (`text/csv` or XLSX), `Cache-Control: no-store` | `format` required (`400` otherwise); `409` when more than `rfi.export.max-rows` (5000) submitted responses; audited as `RESPONSES_EXPORTED`. Cells are sanitised against spreadsheet formula injection. |

## 14. Actuator

| Method | Path | Roles | Response | Notes |
| --- | --- | --- | --- | --- |
| GET | `/actuator/health` (and `/actuator/health/**`) | public | `{"status":"UP"}` | Only `health` is exposed. Used by the container healthcheck; nginx answers `404` for `/actuator/` on the public port. |
