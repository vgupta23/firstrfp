# Roles and permissions

Roles are Keycloak realm roles, carried in the access token (`realm_access.roles`) and mapped to Spring authorities
`ROLE_SME_ROLE`, `ROLE_LEGAL_ROLE`, `ROLE_ADMIN_ROLE`, `ROLE_VENDOR_ROLE`. A user can hold several internal roles (an
admin may give a user any subset of `sme_role`, `legal_role`, `admin_role`); vendor accounts are separate and are never
editable through the admin API.

| Role | Who | Sign-in |
| --- | --- | --- |
| `sme_role` | Subject-matter experts who create and run RFIs | password + TOTP |
| `legal_role` | Legal reviewers: approve RFIs and addenda, vet vendors | password + TOTP |
| `admin_role` | Administrators: internal users, question bank | password + TOTP |
| `vendor_role` | Suppliers | password (no forced OTP) |

The seeded dev accounts are described in your local, untracked `DEFAULTS.md`.

## Rules that apply across the matrix

- **Owner SME** = the SME whose user created the RFI (`rfis.created_by`). Owner-only actions return `403` to other SMEs.
  Legal is never "owner".
- **Staff read access is global:** any SME, Legal or Admin can read every RFI, its history, versions, responses,
  addenda and clarifications.
- **Actively qualified vendor** = status QUALIFIED and `qualified_until` null or in the future. Expiry takes effect at
  once, even before the expiry job runs. Anything that is gated on qualification answers `404` (not `403`) to
  unqualified vendors so that nothing is revealed.
- Role denial by `@PreAuthorize` is `403`; unauthenticated is `401`.

## Permission matrix

Legend: Y allowed, O allowed for the owner SME only, - not allowed, Q allowed for an actively qualified vendor.

| Feature / action | SME | Legal | Admin | Vendor |
| --- | --- | --- | --- | --- |
| `GET /api/me` | Y | Y | Y | Y |
| Register as vendor (public) | - | - | - | anyone |
| **RFIs** | | | | |
| List / view RFIs, history, versions | Y (all) | Y (all) | Y (all) | - |
| Create RFI | Y | - | - | - |
| Edit survey, add bank questions | O (DRAFT, APPROVED) | Y (DRAFT, LEGAL_REVIEW, APPROVED) | - | - |
| Promote a question to the bank | O | Y | - | - |
| Set deadline (before publication) | O | Y | - | - |
| Submit to Legal | O | - | - | - |
| Approve / return | - | Y | - | - |
| Publish / close / extend deadline | O | - | - | - |
| RFI attachments: upload, delete (DRAFT, LEGAL_REVIEW) | O | Y | - | - |
| RFI attachments: list, download | Y | Y | Y | Q (PUBLISHED, or CLOSED and they responded) |
| **Addenda** | | | | |
| Create, edit, submit, delete, attach | O | - | - | - |
| Approve / return | - | Y | - | - |
| List | Y (all states) | Y | Y | Q (PUBLISHED only) |
| **Clarifications** | | | | |
| Ask (PUBLISHED, before deadline, max 20 per vendor per RFI) | - | - | - | Q |
| List all with asker and original text | Y | Y | Y | - |
| Answer / edit answer | O | - | - | - |
| Unpublish an answer | - | Y | - | - |
| See published Q and A and own questions | - | - | - | Q |
| **Responses** | | | | |
| Save draft, submit, withdraw | - | - | - | Q (RFI open) |
| List own responses, view own detail | - | - | - | any vendor status |
| List submitted responses of an RFI | Y | Y | Y | - |
| Export CSV / XLSX | Y | Y | Y | - |
| **Vendor vetting** | | | | |
| Own profile, upload documents, download own documents | - | - | - | Y (any status) |
| List vendors, view detail, download documents | - | Y | Y | - |
| Qualify, reject | - | Y | - | - |
| Pre-vet (mark qualified) | - | Y | Y | - |
| **Question bank** | | | | |
| List, create | Y | Y | Y | - |
| Update, delete (soft) | - | Y | Y | - |
| **Administration** | | | | |
| List, create internal users, change roles, enable/disable | - | - | Y | - |

Admin safeguards: an admin cannot remove their own admin role or disable themselves, the last enabled admin cannot be
demoted or disabled (`409`), and the caller's live Keycloak state is re-checked (a stale token of a demoted admin gets
`403`). Role or enabled changes end the user's Keycloak sessions.

## What a vendor can and cannot see

Can see:

- Their own profile, vetting status, decision note, `qualified_until`, and their own uploaded documents.
- While actively qualified: PUBLISHED RFIs, showing the **latest approved (frozen) version** of the survey, title,
  description, number, deadline; RFI attachments; PUBLISHED addenda and their files; answered clarifications in their
  anonymised public form; their own clarification questions with status.
- Their own responses (draft and last submitted answers) for any RFI, in any vendor status, including after the RFI closed
  or their qualification expired.
- CLOSED RFI files only for RFIs they responded to.

Cannot see:

- RFIs in DRAFT, LEGAL_REVIEW, APPROVED or CLOSED (unless they responded), or the working survey draft.
- RFI creator, audit history, return comments, versions list.
- Other vendors' responses, identities or questions; the original text and asker of a clarification; unpublished answers.
- Addenda that are not PUBLISHED.
- Response attachments of other vendors; staff see a response file only if the submitted answers reference it.
- Another vendor's documents or profile; the full tax ID (nobody gets it back through the API, only the last 4 characters).

After expiry a vendor keeps access to their profile and past responses but `GET /api/vendor/rfis` returns an empty list
and RFI-scoped vendor endpoints answer `404` until they are re-qualified.
