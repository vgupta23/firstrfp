# RFI Portal: Design

Date: 2026-11-25. Status: **draft, awaiting approval**.

## Intent and why
SMEs need a controlled way to issue Requests for Information to vendors. Legal must approve every RFI before vendors see it, and only vetted vendors may respond. Each RFI must be traceable by a unique ID from creation to closure. Today this is assumed to be ad hoc; the portal gives it structure, segregation of duties and an audit trail.

## Goals
- SMEs and Legal build an RFI by picking from a shared question bank and adding RFI-specific questions.
- Lifecycle with explicit status: DRAFT, LEGAL_REVIEW, APPROVED, PUBLISHED, CLOSED. Legal can return an RFI to DRAFT with comments.
- Unique, human-readable RFI ID (e.g. `RFI-2026-0001`) assigned at creation.
- Roles: `sme_role`, `legal_role`, `vendor_role`, `admin_role`.
- Email-based login backed by Keycloak. Internal users (SME, Legal, Admin) are created by Admin. Vendors self-register on a public portal page (see Vendor registration).
- Vendor vetting: vendor registers, uploads signed NDA and credit-check documents, Legal reviews and marks the vendor qualified or rejected. Pre-vetted vendors can be marked qualified directly by Legal or Admin.
- SMEs and Legal see all responses to an RFI, plus history (closed) and active RFIs.
- Full audit log of status changes and key actions.

- Email notifications (in v1): vendor registration and verification (via Keycloak), SME submits to Legal, Legal approves or returns, vendor qualified or rejected, RFI published (to qualified vendors), RFI closed, response received (to SME). Sent through a configurable SMTP server.

## Non-goals
- No external credit-check or e-signature integration in v1 (documents are uploaded and reviewed manually).
- No scoring or evaluation of responses beyond viewing them.
- AI-agent summarization of responses is planned for v2. v1 should keep responses as structured JSON so it can be added later.
- No vendor-to-vendor visibility; vendors never see other responses.

## Anti-goals
- Vendors must never see an RFI that is not PUBLISHED, or one they are not eligible for.
- What Legal approved must be exactly what vendors see.

## Constraints
- Frontend React; database PostgreSQL; backend Spring Boot (my call, see Approaches).
- SurveyJS for questionnaires. Form Library is MIT. Survey Creator needs a paid per-developer license; current price must be confirmed with SurveyJS before purchase (sources conflicted).
- Identity must be swappable to Keycloak without code changes.

## Approaches considered
- **A. Spring Boot + Keycloak from day one + SurveyJS Creator and Form Library.** Mature roles, security and audit support; Keycloak gives registration, email verification and password reset for free. More boilerplate. **Chosen (my call; user did not object).**
- **B. FastAPI + same frontend.** Faster to build, better if Python/AI features are planned; auth, roles and audit are assembled by hand.
- **C. Custom form builder, Form Library only.** Avoids the Creator license, but a good designer is a project in itself. Rejected because every RFI is a unique questionnaire, so the Creator earns its cost.

## Design

### Roles and permissions
| Role | Can |
|---|---|
| sme_role | Create RFIs, edit own DRAFTs, submit to Legal, publish APPROVED RFIs, close, view responses |
| legal_role | Add questions and required clauses, approve or return RFIs in LEGAL_REVIEW, review vendor vetting, view all RFIs and responses |
| vendor_role | Register, upload vetting documents, view PUBLISHED RFIs they are eligible for, submit and edit own response until close |
| admin_role | Manage users and roles, manage question bank, override |

### Lifecycle
DRAFT, SME submits, LEGAL_REVIEW, Legal approves, APPROVED, SME publishes, PUBLISHED, CLOSED. Legal can return LEGAL_REVIEW to DRAFT with comments. Editing an APPROVED RFI returns it to LEGAL_REVIEW. Questions are frozen once APPROVED (version-locked snapshot).

### Question bank
Reusable questions stored as SurveyJS question JSON, with category and tags. An RFI copies chosen questions into its own snapshot, so later bank edits do not change existing RFIs. RFI-specific questions can optionally be promoted to the bank.

### Vendor registration (self-service)
A public page collects the vendor profile; no password is chosen there. On submit the backend creates the Keycloak account (role `vendor_role`, email as username) and Keycloak emails the vendor a link to verify the email and set a password. The response is identical whether or not the email already exists, and registration is rate-limited per IP. After first login the vendor lands on a **Dashboard** showing their vetting status and the RFIs they have responded to (with RFI status). The vendor nav has Dashboard, Active RFIs and Vetting & Profile; Active RFIs is visible but disabled until the vendor is QUALIFIED, then lists currently active (PUBLISHED) RFIs where they pick one to respond.

Profile fields (my proposal, to be confirmed): legal business name; DBA; entity type (LLC, Corporation, Partnership, Sole proprietor, Other); tax ID (EIN/TIN), encrypted at rest and masked in the UI; DUNS number (optional); year established; employee count range; industry / NAICS code (optional); website (optional); registered address; mailing address (optional); one or more owners/principals (name, title, ownership %); the **competent authority**: the one named person (first and last name, title, phone, email) who is authorised to respond to RFIs and make submissions on the vendor's behalf. Their email is the login. v1 is single-person submission: one user account per vendor, no team members or delegates. Registering a tax ID that already belongs to a vendor is treated like an existing email (same response, no new account). Changing the competent authority later is out of scope for v1 (Admin does it manually in Keycloak).

### Vendor vetting
States: REGISTERED, DOCS_SUBMITTED, QUALIFIED or REJECTED. Legal reviews the uploaded NDA and credit-check documents and decides. Only QUALIFIED vendors see published RFIs.

### Responses
One response per vendor per RFI, stored as SurveyJS response JSON. The vendor saves a draft, then explicitly submits; they get a confirmation email with a timestamp, can revise and re-submit until the RFI is CLOSED, and can withdraw. SME and Legal see only the last submitted version. Responses can include file attachments. Visible to SME and Legal only.

### V1 additions (from industry-practice review)
- **Deadlines:** a close date is required to publish. A scheduled job closes RFIs at the deadline and emails reminders (3 days and 1 day before) to qualified vendors without a submitted response. The SME can extend the deadline.
- **Attachments:** SME/Legal can attach documents to an RFI; vendors can attach files to responses. All uploads are virus-scanned and type- and size-limited.
- **Addenda:** a published RFI's questions stay frozen. Corrections go out as addenda (text, optional new deadline, optional attachments). The SME drafts it, Legal approves, and approval publishes it and emails all qualified vendors.
- **Clarification Q&A:** qualified vendors ask questions while an RFI is open. The SME answers; the question is shown anonymised (SME can edit the text) and the answer is visible to all qualified vendors. Legal can see everything and unpublish an answer.
- **Vetting expiry:** qualification expires after 12 months by default (Legal can set the date). Legal is warned 30 days ahead. Expired vendors move to status EXPIRED, lose access to Active RFIs and must re-submit documents.
- **Security:** MFA for SME, Legal and Admin; short sessions; append-only audit log; antivirus scanning; security headers; configurable retention (defaults below).
- **Export:** SME and Legal can export an RFI's submitted responses to CSV or Excel.
- **Retention defaults (to be confirmed by Legal):** closed RFIs and responses kept 7 years; documents of rejected vendors deleted 2 years after rejection.

### Decisions on open questions (my calls, to be confirmed)
- All qualified vendors see all published RFIs (no invitation lists); all SMEs can see all RFIs; responses are not sealed from SMEs/Legal before the deadline; no per-RFI NDA click-through. Each can be added later.

### Data (Postgres, outline)
users (synced from Keycloak), vendors, vendor_documents, question_bank, rfis, rfi_versions (frozen question JSON), rfi_responses, audit_log.

## Left to the builder
Exact table design, RFI ID sequence format, file storage for uploads (local vs object storage), UI layout, notification emails, and Keycloak realm and role setup.

## Open items
- Confirm SurveyJS Creator price and plan.
- Email event list above is my proposal; confirm or adjust. Email delivery (SMTP provider) to be chosen at build time.
