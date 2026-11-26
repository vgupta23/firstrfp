# RFI Portal: Brainstorming Record

Captured from the brainstorming conversation of 2026-11-25 (start of session approx. 15:15 CST; design doc committed 15:53 CST). This is the *why* behind `docs/superpowers/specs/2026-11-25-rfi-portal-design.md` and `docs/superpowers/plans/2026-11-25-rfi-portal-v1.md`. Later sections record decisions made while building (review rulings), because several of them changed the original design.

## 1. The original ask

> Need a portal that can be used by the SMEs to issue RFIs. Once SMEs create the concept, the concept goes to the legal team and it is published on the portal. The portal should let users do basic registration using email address as user login (later integrated with an IDP like Keycloak). SMEs and Legal need to see all responses for an RFI, see history and currently active RFIs. Postgres for the DB. Vendors responding can be qualified (already vetted) or must go through vetting (sign an NDA, complete a credit check, other formalities). Verify whether SurveyJS can be used. Frontend React; backend Spring Boot or Python FastAPI. Recommend options before coding.

## 2. Discovery conversation (what was asked, what was answered)

| # | Question I asked | Answer / decision |
|---|---|---|
| 1 | What does "RFI portal" mean here (construction RFIs, vendor RFIs, other)? | Vendor-facing Requests for Information issued by SMEs. |
| 2 | Is each RFI a unique questionnaire or picked from templates? (decides whether SurveyJS Creator is worth its license) | **Each RFI is unique**, but SMEs and Legal pick from a shared **question bank** and can add RFI-specific questions. |
| 3 | Who publishes? | SME builds the draft, **Legal approves**, **SME publishes** to qualified vendors. Each RFI gets a unique, traceable ID until closed. |
| 4 | Roles | `sme_role`, `legal_role`, `vendor_role`, `admin_role`. |
| 5 | How does a vendor become qualified? | **Legal reviews the NDA and credit check** (uploaded documents) and qualifies or rejects. Pre-vetted vendors can be marked qualified directly. |
| 6 | Vendor onboarding | **Self-service**: vendor registers with profile data; gets an **email to set their password**; then starts vetting; once qualified they pick an active RFI to respond. |
| 7 | Vendor landing page | A **dashboard** showing status of RFIs they responded to. "Active RFIs" is in the nav but **disabled until the vendor is qualified**. |
| 8 | Who responds for a vendor? | **Single person: the "competent authority"**, named at registration. No multi-user vendor teams in v1 (may change later). |
| 9 | Email | Included in v1. |
| 10 | AI summary of responses | **v2.** v1 stores responses as structured JSON so it can be added. |
| 11 | Retention | Defaults accepted: closed RFIs and responses 7 years; rejected vendors' documents 2 years. |
| 12 | Execution method | Subagent-driven development (fresh implementer + reviewer per task). Auto mode through to a Docker Desktop deploy, SurveyJS in **trial mode** until a permanent key exists. |

## 3. Technical findings and approaches

### SurveyJS verdict
- **Form Library (MIT, free)** renders questionnaires in React; the form is JSON, stored in Postgres.
- **Survey Creator (paid, per developer)** is the designer SMEs use. Reseller price listed about $573/yr, SurveyJS's own page "from $2,359"; confirm before purchase. Because every RFI is unique, the Creator is worth it.
- SurveyJS does **not** provide workflow or vendor vetting; those are built in the app.

### Stack options considered
- **A. Spring Boot + Keycloak from day one + SurveyJS Creator/Form Library (chosen).** Mature role/security/audit support; Keycloak gives registration emails, verification, password reset, MFA.
- B. FastAPI: faster to start, but auth/roles/audit assembled by hand.
- C. Custom form builder (no Creator license): a project in itself; rejected.

### Approach rule used throughout
Every task: failing tests first, implementer commits, then an independent reviewer (spec compliance + code quality), then fix rounds until clean. The final whole-branch review comes after all tasks.

## 4. Scope additions from the "industry practice" review (all accepted except multi-user vendors)
Deadlines with auto-close and 3-day/1-day reminders; attachments with virus scanning; response drafts/submit/withdraw with confirmation email; addenda (Legal-approved) to a published RFI; vendor clarification Q&A (anonymised, Legal can unpublish); vetting expiry (12 months, 30-day warning); security hardening (MFA for internal users, short sessions, append-only audit log, headers/CORS) and retention; CSV/Excel export. **Left out of v1:** multiple users per vendor company; invitation lists, sealed bids, per-RFI NDA click-through (defaults decided: all qualified vendors see all published RFIs; SMEs see all RFIs).

## 5. Vendor registration fields (proposed, accepted)
Legal business name, DBA, entity type (LLC, Corporation, Partnership, Sole proprietor, Other), tax ID (encrypted at rest, last 4 shown), DUNS (opt), year established, employee range, NAICS (opt), website (opt), registered address, mailing address (opt), owners/principals (name, title, ownership %, 1..10, total ≤ 100), and the **competent authority** (first/last name, title, phone, email = login).

## 6. Architecture decisions that emerged while building (review rulings)
These were not in the original design; each was forced by a reviewer finding or an integration fact. Details live in the ledger (`.superpowers/sdd/2026-11-25-rfi-portal-v1/progress.md`).

- **Single transition mechanism:** RFI, vendor and addendum state changes go through one Action enum + row lock + audit with real from/to. Early reviews found bypass paths (submit from APPROVED, reopen outside the table).
- **DTOs only**: JPA entities are never returned; vendor DTOs carry the minimum fields (anonymity of clarification askers enforced structurally).
- **Registration anti-enumeration:** public endpoint returns a constant 202, does its work asynchronously (timing oracle removed), rate-limited per IP; orphan Keycloak cleanup is age-gated (24 h) and serialised per email.
- **Roles live only in Keycloak:** "all Legal users" is a Keycloak lookup; admin API re-checks the caller's live state, has a last-admin guard (advisory lock) and ends sessions on demotion.
- **Strict JSON input:** one `JsonInput` helper (no trailing tokens, no duplicate keys, depth/size limits, NUL rejected); later a global NUL-rejecting Jackson module + parameter filter after the same bug class appeared repeatedly (NUL → Postgres 500).
- **SurveyJS safety:** every survey `Model` is created via `createSafeModel` (escapes titles/descriptions/choices, strips survey-level HTML such as `completedHtml`, whose `{placeholder}` substitution would otherwise inject vendor answers as HTML).
- **Uploads:** validate (type + extension + magic bytes + OOXML zip directory checks) and **virus-scan before storing**, fail closed if ClamAV is down; files deleted only after commit; orphans cleaned on rollback.
- **Deadlines exact:** all response writes require RFI PUBLISHED and `closeAt` in the future (Clock-based); jobs use Postgres advisory try-locks (keys 7154001..7154004) with per-item transactions.
- **Qualification expiry applied at request time**, not just by the job: one Java predicate and one SQL fragment guard every "QUALIFIED" check.
- **Security hardening:** MFA via a custom Keycloak browser flow (conditional OTP per role), `admin-cli` direct grants disabled plus an `azp` allow-list in the JWT decoder (closes an MFA bypass found in review), append-only audit trigger, destructive retention constrained to old rejected-vendor documents and abandoned uploads (never RFIs/responses).
- **Error bodies:** only curated `ResponseStatusException` reasons reach clients (`{status,error,message,path}`); no global `include-message`.

## 7. Known limitations accepted for v1
- Tests ran with mocked identity provider except the `@Tag("keycloak")` integration tests; the full browser flow (SPA + OTP) is verified only in the end-to-end task.
- SurveyJS runs in trial mode (banner) until a permanent key is supplied via `VITE_SURVEYJS_LICENSE_KEY`.
- Rate limiters and some locks are per-JVM; multi-instance deployment would need shared state.
- A list of deferred minor findings is kept in the ledger and reviewed in the final whole-branch review.
