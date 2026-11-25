# RFI Portal V1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a portal where SMEs and Legal assemble RFIs from a question bank, Legal approves, SMEs publish to qualified vendors, and vendors respond, with Legal-run vendor vetting, email notifications and a full audit trail.

**Architecture:** Spring Boot REST API (stateless, JWT resource server) over PostgreSQL, with Keycloak as the identity provider. A React SPA authenticates through Keycloak (OIDC) and uses SurveyJS Creator to design RFIs and the SurveyJS Form Library to render them. Workflow rules live in one backend service; the frontend only reflects status.

**Tech Stack:** Java 21, Spring Boot 3.x (Web, Security OAuth2 resource server, Data JPA, Mail, Validation), Flyway, PostgreSQL 16, Keycloak 24+, Testcontainers, JUnit 5; React 18 + TypeScript + Vite, react-router, TanStack Query, oidc-client-ts, survey-core, survey-react-ui, survey-creator-react, Vitest + Testing Library, Playwright; Docker Compose (Postgres, Keycloak, Mailpit).

**Spec:** `docs/superpowers/specs/2026-11-25-rfi-portal-design.md`

## Global Constraints

- Roles are exactly `sme_role`, `legal_role`, `vendor_role`, `admin_role` (Keycloak realm roles, read from the JWT `realm_access.roles` claim).
- RFI statuses are exactly `DRAFT`, `LEGAL_REVIEW`, `APPROVED`, `PUBLISHED`, `CLOSED`. Vendor statuses are exactly `REGISTERED`, `DOCS_SUBMITTED`, `QUALIFIED`, `REJECTED`, `EXPIRED`. Response statuses are exactly `DRAFT`, `SUBMITTED`, `WITHDRAWN`.
- Single-person submission: one user account per vendor, the named competent authority; no team members or delegates in v1.
- RFI ID format `RFI-<year>-<4-digit sequence>` (e.g. `RFI-2026-0001`), assigned at creation, unique, never reused.
- Questions are frozen once an RFI is `APPROVED`; editing an `APPROVED` RFI returns it to `LEGAL_REVIEW`.
- Vendors only ever see `PUBLISHED` RFIs and only when `QUALIFIED`; vendors never see other vendors' responses.
- One response per vendor per RFI; editable and re-submittable until the RFI is `CLOSED`; SME/Legal see only the last submitted version.
- A deadline (`closeAt`) is required to publish. Uploads (vendor documents, RFI attachments, response attachments) are virus-scanned, max 25 MB, types PDF/DOC/DOCX/XLS/XLSX/CSV/PNG/JPG only.
- Qualification lasts 12 months (`rfi.vendor.qualification-months`), Legal can override at qualify time. Retention defaults: closed RFIs and responses 7 years; rejected vendors' documents 2 years (`rfi.retention.*`, to be confirmed by Legal).
- `audit_log` is append-only (enforced in the database).
- Responses and questions are stored as SurveyJS JSON (`jsonb`), so a v2 AI summarizer can read them.
- Every status change and vetting decision writes an `audit_log` row (actor, action, entity, timestamp).
- Email events (v1): RFI submitted to Legal; RFI approved; RFI returned to draft; vendor qualified; vendor rejected; RFI published (to every qualified vendor); RFI closed (to vendors who responded); response submitted (confirmation to the vendor, notice to the RFI's SME); deadline reminders (3 days and 1 day, to qualified vendors with no submitted response); addendum published (to qualified vendors); clarification question asked (to the SME); clarification answered (to qualified vendors); qualification expiring in 30 days (to Legal); vendor qualification expired (to the vendor). SMTP host/port are configuration. The verify-email / set-password email is sent by Keycloak (`execute-actions-email` with `VERIFY_EMAIL` and `UPDATE_PASSWORD`, link lifespan 24h).
- Vendors self-register through a public endpoint with the full vendor profile (spec: Vendor registration). Keycloak's own registration page is disabled. Registration responses never reveal whether an email already exists; registration is rate-limited to 5 requests per IP per hour. Tax ID is encrypted at rest and masked (last 4 digits) in all API responses.
- No external credit-check or e-signature integration. No AI summarization (v2).
- Backend package root `com.rfiportal`; backend in `backend/`, frontend in `frontend/`.

## Review Focus

1. Vendor who is not `QUALIFIED` (or any user) requests an unpublished or ineligible RFI by ID → 404, no data leaked. (Task 7, 9)
2. Registering with an email that already exists, or a burst of registrations from one IP → identical response with no account leak, and rate-limited. (Task 8A)
3. Reminder, auto-close or expiry jobs run twice (restart, two instances) → no duplicate emails, no double audit entries. (Task 17, 22)
4. SMTP server is down → the workflow transition still commits; the failure is logged. (Task 10)
5. Upload of a disallowed file type or oversized file, and submitting an RFI with zero questions → rejected with 400 and a clear message (Task 7, 8, 18). Exported cells that start with `=`, `+`, `-` or `@` must not execute as spreadsheet formulas (Task 24).

**Build order:** Tasks 1–15 as numbered (8A before 8), then 17–24, then 16 last (the end-to-end test covers everything). Tasks 17–24 modify code from earlier tasks; each lists what it changes.

## File Structure

```
docker-compose.yml                      Postgres, Keycloak (imports realm), Mailpit
keycloak/rfi-realm.json                 realm with the four roles, client rfi-portal-spa, email login
backend/pom.xml
backend/src/main/resources/db/migration/V1__init.sql
backend/src/main/java/com/rfiportal/
  security/   SecurityConfig, CurrentUser
  user/       UserAccount, UserRepository, UserSyncFilter
  audit/      AuditLog, AuditService
  bank/       QuestionBankItem, QuestionBankService, QuestionBankController
  rfi/        Rfi, RfiVersion, RfiNumberGenerator, RfiService, RfiWorkflowService, RfiController
  vendor/     Vendor, VendorDocument, VendorService, VendorController, DocumentStorage
  response/   RfiResponse, ResponseService, ResponseController
  notify/     DomainEvents, NotificationService
backend/src/test/java/com/rfiportal/...  mirrors main; AbstractIntegrationTest (Testcontainers Postgres)
frontend/src/{auth,api,pages,components}  Vite React app
frontend/e2e/                           Playwright
```

---

### Task 1: Project scaffold and local environment

**Files:**
- Create: `docker-compose.yml`, `keycloak/rfi-realm.json`, `backend/pom.xml`, `backend/src/main/java/com/rfiportal/RfiPortalApplication.java`, `backend/src/main/resources/application.yml`, `backend/src/test/java/com/rfiportal/AbstractIntegrationTest.java`, `backend/src/test/java/com/rfiportal/HealthTest.java`, `.gitignore`, `README.md`

**Interfaces:**
- Produces: `AbstractIntegrationTest` (abstract base: `@SpringBootTest`, `@AutoConfigureMockMvc`, shared Testcontainers Postgres via `@ServiceConnection`, field `MockMvc mvc`). All later backend tests extend it.

- [ ] **Step 1: Write failing test** `HealthTest.actuatorHealthIsUp`: `GET /actuator/health` returns 200 with `status` = `UP`.
- [ ] **Step 2: Run** `cd backend && ./mvnw test -Dtest=HealthTest`. Expected: FAIL (no project).
- [ ] **Step 3: Scaffold** the Spring Boot project (Web, Security, OAuth2 resource server, JPA, Flyway, PostgreSQL, Mail, Validation, Actuator, Testcontainers). `docker-compose.yml` runs Postgres 16, Keycloak (`--import-realm` from `keycloak/rfi-realm.json`) and Mailpit (SMTP 1025, UI 8025). Realm: four realm roles, public client `rfi-portal-spa` (PKCE, redirect `http://localhost:5173/*`), `registrationAllowed` false, `loginWithEmailAllowed` true, `verifyEmail` true, SMTP pointing at Mailpit, confidential service-account client `rfi-portal-backend` with realm-management roles `manage-users` and `view-users`, plus one seed user per role for dev. `application.yml`: datasource, `spring.security.oauth2.resourceserver.jwt.issuer-uri`, `spring.mail.*`, `rfi.storage.dir`.
- [ ] **Step 4: Run** the test. Expected: PASS.
- [ ] **Step 5: Commit** `chore: scaffold backend and local environment`.

### Task 2: Authentication, roles and user sync

**Files:**
- Create: `security/SecurityConfig.java`, `security/CurrentUser.java`, `user/UserAccount.java`, `user/UserRepository.java`, `user/UserSyncFilter.java`; Test: `security/SecurityTest.java`, `user/UserSyncTest.java`
- Create: `db/migration/V1__init.sql` (full schema from the spec: `users`, `vendors`, `vendor_documents`, `question_bank`, `rfis`, `rfi_versions`, `rfi_responses`, `audit_log`, `rfi_counter`; `rfi_responses` unique on `(rfi_id, vendor_id)`; `rfis.rfi_number` unique)

**Interfaces:**
- Produces: `record CurrentUser(UUID userId, String email, Set<String> roles)` with `boolean has(String role)`; `CurrentUser CurrentUser.from(Authentication)`; controller-argument resolver so handlers can declare `CurrentUser me`. Method security enabled, so `@PreAuthorize("hasRole('SME_ROLE')")`-style checks use role names mapped from the JWT (`sme_role` → authority `ROLE_SME_ROLE`).
- Produces: `UserAccount(UUID id, String keycloakSub, String email)`; `UserRepository.findByKeycloakSub(String)`.

- [ ] **Step 1: Write failing tests** (`SecurityTest`): `noToken_returns401` (`GET /api/me`); `tokenWithSmeRole_returnsRolesAndEmail` (`/api/me` returns `{email, roles:["sme_role"]}` using `jwt()` with `realm_access`). (`UserSyncTest`): `firstRequest_createsUserRow` and `secondRequest_doesNotDuplicate` (row count by `sub` stays 1).
- [ ] **Step 2: Run** `./mvnw test -Dtest='SecurityTest,UserSyncTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** `SecurityConfig` (stateless, JWT converter mapping realm roles to authorities, `/actuator/health` public, `/api/**` authenticated), `UserSyncFilter` (upserts `UserAccount` from `sub`/`email` after authentication), `GET /api/me`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: jwt auth, role mapping and user sync`.

### Task 3: Audit service

**Files:**
- Create: `audit/AuditLog.java`, `audit/AuditService.java`; Test: `audit/AuditServiceTest.java`

**Interfaces:**
- Produces: `void AuditService.record(String entityType, UUID entityId, String action, UUID actorId, Map<String,Object> detail)`; `List<AuditLog> AuditService.history(String entityType, UUID entityId)` ordered oldest first.

- [ ] **Step 1: Write failing test** `record_thenHistory_returnsEntriesInOrder` (two records → history lists them in order with actor and action).
- [ ] **Step 2: Run** `./mvnw test -Dtest=AuditServiceTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the entity (`detail` as `jsonb`) and service.
- [ ] **Step 4: Run** the test. Expected: PASS.
- [ ] **Step 5: Commit** `feat: audit log service`.

### Task 4: RFI creation and unique RFI IDs

**Files:**
- Create: `rfi/Rfi.java`, `rfi/RfiNumberGenerator.java`, `rfi/RfiService.java`, `rfi/RfiController.java`; Test: `rfi/RfiNumberGeneratorTest.java`, `rfi/RfiCreateTest.java`

**Interfaces:**
- Consumes: `CurrentUser`, `AuditService.record`.
- Produces: `Rfi` fields: `UUID id`, `String rfiNumber`, `String title`, `String description`, `RfiStatus status`, `UUID createdBy`, `String surveyJson` (jsonb, current draft), `Instant createdAt`, `Instant closeAt` (nullable). `enum RfiStatus {DRAFT, LEGAL_REVIEW, APPROVED, PUBLISHED, CLOSED}`.
- Produces: `String RfiNumberGenerator.next(int year)` (atomic upsert on `rfi_counter`, formatted `RFI-%d-%04d`); `Rfi RfiService.create(CurrentUser, String title, String description, Instant closeAt)`; `POST /api/rfis` (sme_role only) → 201 with the RFI.

- [ ] **Step 1: Write failing tests**: `next_isSequentialPerYear` (`RFI-2026-0001`, `RFI-2026-0002`, then `RFI-2027-0001`); `next_underConcurrency_producesNoDuplicates` (20 parallel calls → 20 distinct values); `create_asSme_returnsDraftWithNumber`; `create_asVendor_returns403`.
- [ ] **Step 2: Run** `./mvnw test -Dtest='RfiNumberGeneratorTest,RfiCreateTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** with a single-statement `INSERT ... ON CONFLICT (year) DO UPDATE SET last = last + 1 RETURNING last` for the counter; `create` writes an audit entry `RFI_CREATED`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: create RFI with unique number`.

### Task 5: Question bank

**Files:**
- Create: `bank/QuestionBankItem.java`, `bank/QuestionBankService.java`, `bank/QuestionBankController.java`; Test: `bank/QuestionBankTest.java`

**Interfaces:**
- Produces: `QuestionBankItem(UUID id, String category, List<String> tags, String questionJson, boolean active, UUID createdBy)`.
- Produces: `GET /api/bank?category=&q=` (sme, legal, admin); `POST /api/bank` (sme, legal, admin) body `{category, tags, questionJson}`; `PUT /api/bank/{id}` and `DELETE /api/bank/{id}` (soft delete, admin and legal only). `questionJson` must be valid JSON containing a `name` and `type` (else 400).

- [ ] **Step 1: Write failing tests**: `sme_canCreateAndSearchByCategory`; `invalidJson_returns400`; `vendor_cannotReadBank_returns403`; `delete_isSoft_itemHiddenFromList`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=QuestionBankTest`. Expected: FAIL.
- [ ] **Step 3: Implement** service and controller; list returns active items only.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: question bank`.

### Task 6: Editing an RFI's questionnaire

**Files:**
- Modify: `rfi/RfiService.java`, `rfi/RfiController.java`; Test: `rfi/RfiEditTest.java`

**Interfaces:**
- Consumes: `QuestionBankItem` (copy semantics).
- Produces: `Rfi RfiService.updateSurvey(CurrentUser, UUID rfiId, String surveyJson)`; `Rfi RfiService.addBankQuestions(CurrentUser, UUID rfiId, List<UUID> bankItemIds)` (copies each item's `questionJson` into the survey, never references it); `PUT /api/rfis/{id}/survey`; `POST /api/rfis/{id}/questions` body `{bankItemIds}`; `POST /api/rfis/{id}/promote-question` body `{questionName, category, tags}` copies one RFI question into the bank. Rules: SME may edit own RFIs in `DRAFT`; Legal may edit in `DRAFT` and `LEGAL_REVIEW`; editing an `APPROVED` RFI (SME owner or Legal) sets status `LEGAL_REVIEW`; `PUBLISHED`/`CLOSED` → 409.

- [ ] **Step 1: Write failing tests**: `smeEditsOwnDraft_ok`; `smeEditsOthersDraft_403`; `legalEditsInLegalReview_ok`; `editApproved_movesBackToLegalReview`; `editPublished_409`; `addBankQuestions_copiesIntoSurvey_andLaterBankEditDoesNotChangeRfi`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=RfiEditTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the permission and state checks in `RfiService`; survey JSON must be valid JSON (400 otherwise).
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: edit RFI questionnaire from question bank`.

### Task 7: Workflow, versions and visibility

**Files:**
- Create: `rfi/RfiVersion.java`, `rfi/RfiWorkflowService.java`; Modify: `rfi/RfiController.java`; Test: `rfi/RfiWorkflowTest.java`, `rfi/RfiVisibilityTest.java`
- Create: `notify/DomainEvents.java` (event records only; listeners come in Task 10)

**Interfaces:**
- Consumes: `AuditService`, `RfiService`, `Vendor.status` (Task 8 provides `VendorService.isQualified(UUID userId)`; stub it in tests until then).
- Produces: `RfiWorkflowService.submit(CurrentUser, UUID)` (SME owner, `DRAFT`→`LEGAL_REVIEW`, 400 if survey has no questions); `approve(CurrentUser, UUID)` (legal, `LEGAL_REVIEW`→`APPROVED`, writes an `RfiVersion(rfiId, versionNo, surveyJson, approvedBy, approvedAt)`); `returnToDraft(CurrentUser, UUID, String comment)` (legal, comment required); `publish(CurrentUser, UUID)` (SME owner, `APPROVED`→`PUBLISHED`); `close(CurrentUser, UUID)` (SME owner, `PUBLISHED`→`CLOSED`). Invalid transitions → 409. Endpoints: `POST /api/rfis/{id}/{submit|approve|return|publish|close}`.
- Produces events: `RfiSubmitted, RfiApproved, RfiReturned, RfiPublished, RfiClosed` (each carries `UUID rfiId`), published via `ApplicationEventPublisher`.
- Produces listing: `GET /api/rfis?scope=active|history` for sme/legal/admin (active = not `CLOSED`); `GET /api/rfis/{id}`; `GET /api/rfis/{id}/history` (audit entries). `GET /api/vendor/rfis` and `GET /api/vendor/rfis/{id}` for vendors return only `PUBLISHED` RFIs and only for `QUALIFIED` vendors, serving the latest `RfiVersion.surveyJson`; otherwise 404.

- [ ] **Step 1: Write failing tests**: `happyPath_draftToClosed_recordsAuditAtEachStep`; `submitWithNoQuestions_400`; `smeCannotApprove_403`; `legalCannotPublish_403`; `returnWithoutComment_400`; `approveCreatesFrozenVersion_andLaterDraftEditDoesNotChangeIt`; `publishFromDraft_409`; `qualifiedVendor_seesPublishedRfi`; `unqualifiedVendor_getsNotFound_forPublishedRfi`; `vendor_getsNotFound_forApprovedButUnpublishedRfi`; `scopeActiveExcludesClosed_scopeHistoryOnlyClosed`.
- [ ] **Step 2: Run** `./mvnw test -Dtest='RfiWorkflowTest,RfiVisibilityTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the transition table in one place (`Map<RfiStatus, Set<RfiStatus>>`) plus role checks; each successful transition audits and publishes its event after the DB write.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: RFI workflow, versions and vendor visibility`.

### Task 8A: Vendor self-registration (build before Task 8)

**Files:**
- Create: `keycloak/KeycloakAdminClient.java` (interface) and `KeycloakAdminClientImpl.java`, `vendor/VendorRegistrationController.java`, `vendor/VendorRegistrationService.java`, `vendor/VendorProfile.java` (embeddable/columns on `Vendor`), `vendor/Owner.java`, `vendor/TaxIdConverter.java`, `security/RateLimitFilter.java`; Modify: `db/migration/V1__init.sql` (vendor profile columns, `vendor_owners` table), `SecurityConfig` (permit `POST /api/public/vendor-registration`); Test: `vendor/VendorRegistrationTest.java`, `vendor/TaxIdConverterTest.java`

**Interfaces:**
- Produces: `interface KeycloakAdminClient { String createVendorUser(String email, String firstName, String lastName); void sendSetPasswordEmail(String keycloakUserId); Optional<String> findUserIdByEmail(String email); }` (impl uses the `rfi-portal-backend` service account; assigns `vendor_role`, sets required actions `VERIFY_EMAIL` and `UPDATE_PASSWORD`). Task 15's admin user service reuses this client.
- Produces: `POST /api/public/vendor-registration` (no auth) with body `{legalName, dba, entityType, taxId, duns, yearEstablished, employeeRange, naics, website, registeredAddress{line1,line2,city,state,postalCode,country}, mailingAddress, owners:[{name,title,ownershipPercent}], competentAuthority{firstName,lastName,title,phone,email}}` (the one person authorised to respond and submit; their email is the login); validation: `legalName`, `entityType`, `taxId`, `registeredAddress`, at least one owner, all `competentAuthority` fields required, email valid; ownership percents each 0–100 and total ≤ 100. Always returns `202 Accepted` with the same body for new and existing emails. Creates the `Vendor` (status `REGISTERED`) and `UserAccount` link, then calls `sendSetPasswordEmail`.
- Produces: `TaxIdConverter` (AES-GCM, key from `rfi.crypto.key`); API responses expose `taxIdLast4` only.

- [ ] **Step 1: Write failing tests**: `validRegistration_returns202_createsVendorRegistered_andSendsSetPasswordEmail` (mock `KeycloakAdminClient`); `existingEmail_returnsIdentical202_andCreatesNoSecondVendor`; `existingTaxIdWithNewEmail_returnsIdentical202_andCreatesNoAccount`; `missingCompetentAuthority_400`; `missingLegalName_400`; `ownershipOver100_400`; `sixthRequestFromSameIpWithinHour_429`; `taxId_isEncryptedInDb_andResponseShowsLast4Only`; `keycloakFailure_rollsBackVendorRow_returns503`.
- [ ] **Step 2: Run** `./mvnw test -Dtest='VendorRegistrationTest,TaxIdConverterTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the service so the Keycloak user is created first, then the DB rows in one transaction; on DB failure delete the Keycloak user. Rate limit with an in-memory per-IP bucket (Bucket4j or equivalent).
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: vendor self-registration with keycloak set-password email`.

### Task 8: Vendor documents and vetting

**Files:**
- Create: `vendor/Vendor.java`, `vendor/VendorDocument.java`, `vendor/VendorService.java`, `vendor/VendorController.java`, `vendor/DocumentStorage.java`, `vendor/LocalDocumentStorage.java`; Test: `vendor/VendorVettingTest.java`, `vendor/DocumentUploadTest.java`

**Interfaces:**
- Produces: `Vendor(UUID id, UUID userId, String companyName, VendorStatus status, String decisionNote)`; `enum VendorStatus {REGISTERED, DOCS_SUBMITTED, QUALIFIED, REJECTED}`; `enum DocumentType {NDA, CREDIT_CHECK, OTHER}`.
- Consumes: `Vendor` and profile from Task 8A (the vendor row already exists after registration; `Vendor.companyName` in this plan means `legalName`).
- Produces: `Vendor VendorService.updateProfile(CurrentUser, VendorProfileUpdate)` (`PUT /api/vendor/profile`, vendor_role; allowed while `REGISTERED`, `DOCS_SUBMITTED` or `REJECTED`, 409 once `QUALIFIED`); `VendorDocument uploadDocument(CurrentUser, DocumentType, MultipartFile)` (`POST /api/vendor/documents`; allowed types PDF/PNG/JPG, max 10 MB, else 400; moves `REGISTERED`→`DOCS_SUBMITTED` once both an NDA and a CREDIT_CHECK exist); `GET /api/vendor/profile`; `GET /api/vendors?status=` (legal, admin); `GET /api/vendors/{id}/documents/{docId}` download (legal, admin); `qualify(CurrentUser, UUID vendorId, String note)` and `reject(CurrentUser, UUID vendorId, String note)` (legal; note required for reject; allowed from `DOCS_SUBMITTED`/`REJECTED`/`QUALIFIED`); `markPreVetted(CurrentUser, UUID vendorId)` (legal or admin, any status → `QUALIFIED`, audited as `VENDOR_PREVETTED`); `boolean isQualified(UUID userId)`. Endpoints: `POST /api/vendors/{id}/{qualify|reject|prevet}`. Events: `VendorQualified, VendorRejected` (carry `UUID vendorId`).
- `DocumentStorage`: `String save(UUID vendorId, MultipartFile)` returning an opaque path, `InputStream load(String path)`; storage dir from `rfi.storage.dir`.

- [ ] **Step 1: Write failing tests**: `uploadBothDocs_movesToDocsSubmitted`; `uploadOnlyNda_staysRegistered`; `uploadExe_400`; `uploadOver10MB_400`; `legalQualifies_vendorBecomesQualified_andAudited`; `rejectWithoutNote_400`; `smeCannotQualify_403`; `vendorCannotDownloadOtherVendorsDocument_403`; `prevet_skipsDocuments`.
- [ ] **Step 2: Run** `./mvnw test -Dtest='VendorVettingTest,DocumentUploadTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** with content-type and extension checks (not just the extension); stored filenames are generated UUIDs, never the client name.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: vendor registration, documents and vetting`.

### Task 9: Vendor responses

**Files:**
- Create: `response/RfiResponse.java`, `response/ResponseService.java`, `response/ResponseController.java`; Test: `response/ResponseTest.java`

**Interfaces:**
- Consumes: `VendorService.isQualified`, `RfiVersion`.
- Produces: `RfiResponse(UUID id, UUID rfiId, UUID versionId, UUID vendorId, String answersJson, Instant submittedAt, Instant updatedAt)`; `RfiResponse ResponseService.submitOrUpdate(CurrentUser, UUID rfiId, String answersJson)` (`PUT /api/vendor/rfis/{id}/response`; qualified vendor, RFI `PUBLISHED`; 404 if not visible, 409 if `CLOSED`); `GET /api/vendor/rfis/{id}/response` (own); `GET /api/vendor/responses` (own, vendor_role; any vendor status) returns `[{rfiId, rfiNumber, title, rfiStatus, updatedAt}]` for the dashboard, newest first; `GET /api/rfis/{id}/responses` (sme owner, legal, admin) lists all responses with vendor company name. Event `ResponseReceived(UUID rfiId, UUID vendorId)` published on first submission only.

- [ ] **Step 1: Write failing tests**: `vendorResponses_listsOnlyOwn_withRfiStatus`; `qualifiedVendor_submits_thenUpdates_keepsOneRow`; `afterClose_409`; `unqualifiedVendor_404`; `vendorCannotReadAnotherVendorsResponse`; `smeAndLegal_seeAllResponses`; `vendorCannotListAllResponses_403`; `responseIsBoundToApprovedVersion`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=ResponseTest`. Expected: FAIL.
- [ ] **Step 3: Implement**; validate `answersJson` is JSON; store `versionId` of the version the vendor saw.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: vendor responses`.

### Task 10: Email notifications

**Files:**
- Create: `notify/NotificationService.java`, `notify/EmailTemplates.java`; Test: `notify/NotificationTest.java`

**Interfaces:**
- Consumes: the events from Tasks 7, 8, 9.
- Produces: `NotificationService` with `@TransactionalEventListener(phase = AFTER_COMMIT)` methods for each event, sending via `JavaMailSender` (plain-text templates containing RFI number, title and a link built from `rfi.public-base-url`). Recipients: submitted → all legal users; approved/returned → RFI creator; published → all qualified vendors; closed → vendors who responded; vendor qualified/rejected → that vendor; response received → RFI creator. Send failures are caught, logged, and never propagate.

- [ ] **Step 1: Write failing tests** (GreenMail or mocked `JavaMailSender`): `submit_emailsAllLegalUsers`; `publish_emailsOnlyQualifiedVendors`; `close_emailsOnlyRespondents`; `responseReceived_emailsSme_onlyFirstSubmission`; `smtpDown_workflowStillCommits_andNoException`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=NotificationTest`. Expected: FAIL.
- [ ] **Step 3: Implement** listeners; user emails come from `UserAccount.email`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: email notifications`.

### Task 11: Frontend scaffold and authentication

**Files:**
- Create: `frontend/` (Vite React TS), `src/auth/AuthProvider.tsx`, `src/auth/RequireRole.tsx`, `src/api/client.ts`, `src/App.tsx`, `src/pages/Home.tsx`; Test: `src/auth/RequireRole.test.tsx`

**Interfaces:**
- Produces: `useAuth(): {user: {email: string; roles: string[]} | null; login(): void; logout(): void; token(): Promise<string>}`; `<RequireRole roles={string[]}>` renders children only if the user has one of the roles, else a "not allowed" message; `api<T>(path: string, init?: RequestInit): Promise<T>` adds the bearer token and throws `ApiError {status: number; message: string}`. OIDC via `oidc-client-ts` against the Keycloak realm; config from `VITE_KEYCLOAK_URL`, `VITE_API_URL`.
- Home redirects each role to its landing page: sme/legal → `/rfis`, vendor → `/vendor`, admin → `/admin`.

- [ ] **Step 1: Write failing tests**: `RequireRole_rendersChildren_whenRoleMatches`; `RequireRole_showsNotAllowed_whenRoleMissing`.
- [ ] **Step 2: Run** `cd frontend && npm test -- RequireRole`. Expected: FAIL.
- [ ] **Step 3: Implement** the files above; add `react-router` routes as stubs per later tasks.
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(frontend): scaffold, oidc login, role guard`.

### Task 12: RFI builder (SME and Legal)

**Files:**
- Create: `src/pages/RfiList.tsx`, `src/pages/RfiBuilder.tsx`, `src/components/QuestionBankPicker.tsx`, `src/components/StatusBadge.tsx`, `src/api/rfis.ts`; Test: `src/pages/RfiBuilder.test.tsx`, `src/components/QuestionBankPicker.test.tsx`

**Interfaces:**
- Consumes: Task 4–7 endpoints.
- Produces: `RfiList` with Active/History tabs and status badges, "New RFI" for SMEs; `RfiBuilder` hosting `survey-creator-react` bound to `rfi.surveyJson`, a save action (`PUT /api/rfis/{id}/survey`), the bank picker (search + add selected via `POST /api/rfis/{id}/questions`), "Add to bank" per question, and buttons shown by status and role (Submit for Legal review; Approve / Return with comment; Publish; Close). The SurveyJS license key comes from `VITE_SURVEYJS_LICENSE_KEY`. Builder is read-only when the user's role cannot edit the current status.

- [ ] **Step 1: Write failing tests**: `Builder_showsSubmitButton_forSmeOnDraft`; `Builder_showsApproveAndReturn_forLegalInReview_andReturnNeedsComment`; `Builder_isReadOnly_whenPublished`; `Picker_filtersByCategory_andAddsSelected`.
- [ ] **Step 2: Run** `npm test -- RfiBuilder QuestionBankPicker`. Expected: FAIL.
- [ ] **Step 3: Implement**; mock the API module in tests, do not mount the real Creator (stub it).
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(frontend): RFI list and builder`.

### Task 13: Responses and history views (SME and Legal)

**Files:**
- Create: `src/pages/RfiResponses.tsx`, `src/components/ResponseViewer.tsx`, `src/components/AuditTimeline.tsx`; Test: `src/pages/RfiResponses.test.tsx`

**Interfaces:**
- Consumes: `GET /api/rfis/{id}/responses`, `GET /api/rfis/{id}/history`.
- Produces: a page listing each vendor's response (rendered read-only with the Form Library `Model` using the response's version JSON and `mode = "display"`), and an audit timeline for the RFI.

- [ ] **Step 1: Write failing tests**: `lists_oneRowPerVendor_withCompanyName`; `timeline_showsActionsInOrder`.
- [ ] **Step 2: Run** `npm test -- RfiResponses`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(frontend): responses and audit timeline`.

### Task 14: Vendor portal

**Files:**
- Create: `src/pages/vendor/VendorHome.tsx`, `src/pages/vendor/VendorProfile.tsx`, `src/pages/vendor/VendorRfiList.tsx`, `src/pages/vendor/VendorRespond.tsx`; Test: `src/pages/vendor/*.test.tsx`

**Interfaces:**
- Consumes: Task 8, 7, 9 vendor endpoints.
- Produces: public `/register` page (no login) with the full profile form from Task 8A, validation matching the backend, and a "check your email to set your password" confirmation that looks identical for new and existing emails; vendor shell with a left nav of three items: **Dashboard** (landing page for every vendor), **Active RFIs**, **Vetting & Profile**. The Active RFIs item is always visible but disabled (greyed, not clickable, tooltip "Available once you are qualified") until `Vendor.status` is `QUALIFIED`; direct URL access while unqualified redirects to the Dashboard. The Dashboard shows a vetting status banner (with Legal's note and a link to Vetting & Profile while not qualified) and, below it, a table of the RFIs the vendor has responded to: RFI number, title, RFI status (`PUBLISHED`/`CLOSED`), response last updated, with a link to view/edit the response (edit only while `PUBLISHED`); empty state before any response. Active RFIs lists published RFIs, from which the vendor picks one to respond; respond page uses the Form Library, saves with `PUT /api/vendor/rfis/{id}/response`, and is read-only when the RFI is closed.

- [ ] **Step 1: Write failing tests**: `register_showsSameConfirmation_onSuccessAndOnConflict`; `register_blocksSubmit_whenOwnershipExceeds100`; `landing_isDashboard_forEveryVendorStatus`; `nav_activeRfisDisabled_untilQualified_andEnabledAfter`; `activeRfisUrl_redirectsToDashboard_whenNotQualified`; `dashboard_listsRespondedRfis_withStatus_andEmptyStateOtherwise`; `profile_showsStatusAndRejectionNote`; `rfiList_blockedMessage_whenNotQualified`; `respond_submitsAnswers`; `respond_readOnly_whenClosed`.
- [ ] **Step 2: Run** `npm test -- vendor`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(frontend): vendor portal`.

### Task 15: Legal vetting queue, question bank page and admin

**Files:**
- Create: `src/pages/VettingQueue.tsx`, `src/pages/QuestionBankPage.tsx`, `src/pages/admin/AdminHome.tsx`; Test: `src/pages/VettingQueue.test.tsx`
- Modify (backend): add `GET /api/admin/users` and `PUT /api/admin/users/{id}/roles` (admin only) which call the Keycloak admin REST API via a service account; Test: `admin/AdminUsersTest.java`

**Interfaces:**
- Produces: vetting queue (list `DOCS_SUBMITTED` vendors, download documents, Qualify / Reject with note, Pre-vet action); bank page (search, add, edit, deactivate); admin page listing users with role assignment.
- Backend: `AdminUserService.listUsers()`, `setRoles(String keycloakSub, Set<String> roles)` and `createInternalUser(String email, String role)` (sends the set-password email) via the `KeycloakAdminClient` from Task 8A.

- [ ] **Step 1: Write failing tests**: frontend `Queue_rejectRequiresNote`; backend `nonAdmin_403` and `setRoles_callsKeycloakAdminClient` (mock the client).
- [ ] **Step 2: Run** `npm test -- VettingQueue` and `./mvnw test -Dtest=AdminUsersTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** both. Expected: PASS.
- [ ] **Step 5: Commit** `feat: vetting queue, bank page, admin user roles`.

### Task 17: Deadlines, auto-close and reminders

**Files:**
- Create: `rfi/RfiDeadlineJob.java`, `rfi/ReminderLog.java` (+ migration `V2__deadlines.sql`: `reminder_log(rfi_id, vendor_id, kind, sent_at)` unique on the first three); Modify: `rfi/RfiWorkflowService.java`, `rfi/RfiController.java`, `notify/DomainEvents.java`; Test: `rfi/RfiDeadlineTest.java`; Frontend: `src/pages/RfiBuilder.tsx`, `src/pages/vendor/VendorDashboard.tsx`

**Interfaces:**
- Produces: `publish` now returns 400 unless `closeAt` is set and in the future; `Rfi RfiWorkflowService.extend(CurrentUser, UUID rfiId, Instant newCloseAt)` (`POST /api/rfis/{id}/extend`, SME owner, `PUBLISHED` only, new date must be later than current); `RfiDeadlineJob.run(Clock)` (`@Scheduled` every minute, guarded by a DB advisory lock so two instances do not both run): closes `PUBLISHED` RFIs with `closeAt <= now` (audit actor "system", publishes `RfiClosed`) and, for RFIs closing in ≤3 days and ≤1 day, publishes `DeadlineReminder(rfiId, vendorId, kind)` for each qualified vendor with no `SUBMITTED` response, recording `reminder_log` first so each (rfi, vendor, kind) is sent once. Vendor pages show the deadline and a countdown.

- [ ] **Step 1: Write failing tests**: `publishWithoutCloseAt_400`; `publishWithPastCloseAt_400`; `jobClosesExpiredRfi_andAudits`; `jobRunTwice_sendsEachReminderOnce`; `reminderSkipsVendorsWhoAlreadySubmitted`; `extendMovesDeadline_andRejectsEarlierDate`; frontend `Dashboard_showsDeadlineCountdown`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=RfiDeadlineTest`. Expected: FAIL.
- [ ] **Step 3: Implement** with an injectable `Clock` so tests control time.
- [ ] **Step 4: Run** backend and `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat: deadlines, auto-close and reminders`.

### Task 18: Attachments and virus scanning

**Files:**
- Create: `files/VirusScanner.java` (interface), `files/ClamAvScanner.java`, `files/Attachment.java`, `files/AttachmentService.java`, `files/AttachmentController.java`; Modify: `docker-compose.yml` (ClamAV service), `vendor/DocumentStorage.java`/`VendorService.java` (scan before saving), `db/migration` (`V3__attachments.sql`); Test: `files/AttachmentTest.java`; Frontend: SurveyJS file-question upload handler in `src/components/SurveyFileUpload.ts`, attachment lists in `RfiBuilder.tsx` and `VendorRespond.tsx`

**Interfaces:**
- Produces: `interface VirusScanner { ScanResult scan(InputStream) }` (`ScanResult {CLEAN, INFECTED, UNAVAILABLE}`); every upload path rejects `INFECTED` with 400 and `UNAVAILABLE` with 503 (fail closed); size and type rules from Global Constraints (400). `Attachment(UUID id, String ownerType {RFI|RESPONSE|ADDENDUM}, UUID ownerId, String originalName, String storagePath, long size, UUID uploadedBy)`. Endpoints: `POST /api/rfis/{id}/attachments` (SME owner or Legal, only in `DRAFT`/`LEGAL_REVIEW`), `GET /api/attachments/{id}` (download with permission by owner type: RFI attachments to staff and eligible qualified vendors; response attachments to the owning vendor and staff), `POST /api/vendor/rfis/{id}/response/attachments` (qualified vendor, response not `CLOSED`) returning `{fileId, name}` for use as the SurveyJS file-question value. Stored names are UUIDs.

- [ ] **Step 1: Write failing tests**: `infectedFile_400_andNotStored`; `scannerDown_503`; `disallowedType_400` (e.g. `.exe`, and `.pdf` with exe content); `over25MB_400`; `vendorCannotDownloadAnotherVendorsResponseAttachment_403`; `unqualifiedVendorCannotDownloadRfiAttachment_404`; `vendorDocsUploadAlsoScanned`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=AttachmentTest`. Expected: FAIL.
- [ ] **Step 3: Implement** ClamAV via the clamd INSTREAM protocol; tests use a fake `VirusScanner` bean and one Testcontainers ClamAV test (EICAR string) tagged `slow`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: attachments with virus scanning`.

### Task 19: Draft, submit, withdraw and confirmation

**Files:**
- Modify: `response/RfiResponse.java`, `response/ResponseService.java`, `response/ResponseController.java`, `notify/NotificationService.java`, `db/migration` (`V4__response_status.sql`); Test: `response/ResponseSubmitTest.java`; Frontend: `src/pages/vendor/VendorRespond.tsx`, `src/pages/RfiResponses.tsx`

**Interfaces:**
- Changes `RfiResponse` to hold `String draftJson`, `String submittedJson` (nullable), `ResponseStatus status {DRAFT, SUBMITTED, WITHDRAWN}`, `Instant submittedAt`. `PUT /api/vendor/rfis/{id}/response` now saves `draftJson` only (status stays `DRAFT`, or stays `SUBMITTED` while the draft differs); `POST /api/vendor/rfis/{id}/response/submit` copies draft to `submittedJson`, sets `SUBMITTED`, `submittedAt = now`, returns 400 if required questions are unanswered; `POST /api/vendor/rfis/{id}/response/withdraw` sets `WITHDRAWN` (hidden from SME/Legal; the vendor can re-submit while open). All return 409 after close. `GET /api/rfis/{id}/responses` and exports expose only `submittedJson` of `SUBMITTED` responses. `ResponseReceived` becomes `ResponseSubmitted(rfiId, vendorId, firstSubmission)`: confirmation email (with RFI number and timestamp) to the vendor every time, notice to SME on first submission only. Dashboard shows response status.

- [ ] **Step 1: Write failing tests**: `saveDraft_isInvisibleToSme`; `submit_makesVisible_andSendsConfirmationWithTimestamp`; `editAfterSubmit_smeStillSeesLastSubmittedUntilResubmit`; `withdraw_hidesFromSme_andAllowsResubmitWhileOpen`; `submitWithMissingRequiredAnswers_400`; `anyChangeAfterClose_409`; frontend `Respond_showsSaveDraftAndSubmitButtons_andConfirmDialog`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=ResponseSubmitTest`. Expected: FAIL.
- [ ] **Step 3: Implement**; update Task 9/13/14 tests that assumed a single `answersJson`.
- [ ] **Step 4: Run** all backend and frontend tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: response drafts, submit, withdraw, confirmation`.

### Task 20: Addenda

**Files:**
- Create: `rfi/Addendum.java`, `rfi/AddendumService.java`, `rfi/AddendumController.java`, `db/migration/V5__addenda.sql`; Modify: `notify/NotificationService.java`; Test: `rfi/AddendumTest.java`; Frontend: `src/components/AddendumPanel.tsx` (staff and vendor views)

**Interfaces:**
- Produces: `Addendum(UUID id, UUID rfiId, int number, String title, String body, Instant newCloseAt, AddendumStatus status {DRAFT, LEGAL_REVIEW, PUBLISHED}, UUID createdBy)`. Endpoints: `POST /api/rfis/{id}/addenda` (SME owner, RFI `PUBLISHED`), `POST /api/addenda/{id}/submit` (SME), `POST /api/addenda/{id}/approve` and `/return` (legal; approval publishes immediately and, if `newCloseAt` is set and later than current, updates the RFI deadline; audited), `GET /api/rfis/{id}/addenda` (staff; and qualified vendors see `PUBLISHED` only). Questions of the RFI are never changed by an addendum. Event `AddendumPublished(rfiId, addendumId)` emails every qualified vendor. Addendum attachments reuse Task 18 (`ownerType=ADDENDUM`).

- [ ] **Step 1: Write failing tests**: `smeCanOnlyCreateAddendumOnPublishedRfi`; `legalApproval_publishesAndExtendsDeadline`; `earlierNewCloseAt_400`; `vendorSeesOnlyPublishedAddenda`; `addendumPublished_emailsQualifiedVendors`; `rfiQuestionsUnchangedAfterAddendum`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=AddendumTest`. Expected: FAIL.
- [ ] **Step 3: Implement**, with `number` assigned sequentially per RFI.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: RFI addenda`.

### Task 21: Clarification Q&A

**Files:**
- Create: `qa/Clarification.java`, `qa/ClarificationService.java`, `qa/ClarificationController.java`, `db/migration/V6__clarifications.sql`; Test: `qa/ClarificationTest.java`; Frontend: `src/components/ClarificationsPanel.tsx`

**Interfaces:**
- Produces: `Clarification(UUID id, UUID rfiId, UUID askedByVendorId, String questionText, String publicQuestionText, String answerText, ClarificationStatus status {OPEN, ANSWERED, UNPUBLISHED}, Instant askedAt, Instant answeredAt)`. `POST /api/vendor/rfis/{id}/clarifications` (qualified vendor, RFI `PUBLISHED`, max 2000 chars); `POST /api/clarifications/{id}/answer` body `{publicQuestionText, answerText}` (SME owner; publishes immediately); `POST /api/clarifications/{id}/unpublish` (legal, audited); `GET /api/rfis/{id}/clarifications` (staff: all fields; qualified vendors: only `ANSWERED` items with `publicQuestionText` and `answerText`, never the asker or original text). Events: `ClarificationAsked` (email SME), `ClarificationAnswered` (email qualified vendors).

- [ ] **Step 1: Write failing tests**: `vendorQuestionAfterClose_409`; `vendorsNeverSeeAskerOrOriginalText`; `answerPublishesSanitisedQuestion_andEmailsVendors`; `unpublishHidesFromVendors`; `unqualifiedVendorCannotAsk_404`; `smeNotOwner_cannotAnswer_403`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=ClarificationTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: vendor clarification Q&A`.

### Task 22: Vetting expiry

**Files:**
- Create: `vendor/QualificationExpiryJob.java`; Modify: `vendor/Vendor.java` (`Instant qualifiedUntil`), `vendor/VendorService.java`, `vendor/VendorStatus.java` (add `EXPIRED`), `notify/NotificationService.java`, `db/migration/V7__qualification_expiry.sql`; Test: `vendor/QualificationExpiryTest.java`; Frontend: vetting queue shows expiry date and "expiring soon" filter; vendor Dashboard banner for `EXPIRED`

**Interfaces:**
- Changes: `qualify(CurrentUser, UUID vendorId, String note, Optional<Instant> qualifiedUntil)` (default now + `rfi.vendor.qualification-months`). `QualificationExpiryJob.run(Clock)` (daily, advisory lock): emails Legal once when `qualifiedUntil` is within 30 days (`expiry_warning_sent` flag), and sets `QUALIFIED` vendors past `qualifiedUntil` to `EXPIRED` (audited, `VendorExpired` event emails the vendor). `EXPIRED` vendors are treated as not qualified (`isQualified` false), can upload new documents (→ `DOCS_SUBMITTED`) and be re-qualified. Already `SUBMITTED` responses remain visible.

- [ ] **Step 1: Write failing tests**: `qualifyDefaultsToTwelveMonths`; `warningSentOnceAt30Days`; `expiredVendorLosesAccessToActiveRfis_butKeepsSubmittedResponses`; `jobRunTwice_noDuplicateWarning`; `reupload_movesExpiredToDocsSubmitted`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=QualificationExpiryTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: vendor qualification expiry`.

### Task 23: Security hardening and retention

**Files:**
- Modify: `keycloak/rfi-realm.json` (MFA, session settings), `security/SecurityConfig.java`, `db/migration/V8__audit_append_only.sql`; Create: `retention/RetentionJob.java`; Test: `security/HardeningTest.java`, `retention/RetentionJobTest.java`

**Interfaces:**
- Realm: conditional OTP required for `sme_role`, `legal_role`, `admin_role`; access token lifespan 5 min, SSO idle 30 min, SSO max 10 h; brute-force detection on. Backend: security headers (CSP, HSTS, `X-Content-Type-Options`, `Referrer-Policy`, frame deny), CORS limited to `rfi.public-base-url`. Migration: trigger raising an exception on `UPDATE` or `DELETE` of `audit_log`. `RetentionJob.run(Clock)` (daily): deletes documents and attachments of vendors `REJECTED` longer than `rfi.retention.rejected-vendor-documents-years` (2), and anonymises nothing else; closed RFIs and responses are only flagged `purge_eligible` after `rfi.retention.closed-rfi-years` (7), never auto-deleted in v1.

- [ ] **Step 1: Write failing tests**: `auditUpdateOrDelete_throws`; `responsesCarrySecurityHeaders`; `corsRejectsForeignOrigin`; `retention_deletesOldRejectedVendorDocs_butNotRecent`; `retention_flagsButDoesNotDeleteOldClosedRfis`.
- [ ] **Step 2: Run** `./mvnw test -Dtest='HardeningTest,RetentionJobTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** Document the MFA setup and retention settings in `README.md`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: security hardening and retention`.

### Task 24: Response export

**Files:**
- Create: `response/ResponseExportService.java`, `response/CellSanitizer.java`; Modify: `response/ResponseController.java`; Test: `response/ResponseExportTest.java`; Frontend: export buttons in `src/pages/RfiResponses.tsx`

**Interfaces:**
- Produces: `GET /api/rfis/{id}/responses/export?format=csv|xlsx` (SME owner, Legal, Admin): one row per vendor with a `SUBMITTED` response, columns `Vendor, Submitted at` then one column per question in the approved version (title as header; multi-value answers joined with `; `; attachments as file names). `String CellSanitizer.safe(String)` prefixes a `'` to any value starting with `=`, `+`, `-` or `@`. Uses Apache POI for xlsx. Each export is audited.

- [ ] **Step 1: Write failing tests**: `csv_hasOneRowPerSubmittedVendor_andExcludesDraftsAndWithdrawn`; `cellStartingWithEquals_isNeutralised`; `multiValueAnswerJoined`; `vendorCannotExport_403`; `exportIsAudited`.
- [ ] **Step 2: Run** `./mvnw test -Dtest=ResponseExportTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat: export responses to csv and xlsx`.

### Task 16: End-to-end smoke test and docs (build last)

**Files:**
- Create: `frontend/e2e/lifecycle.spec.ts`, `frontend/playwright.config.ts`; Modify: `README.md`

**Interfaces:**
- Consumes: the full stack via `docker-compose up` with the seed users from Task 1.

- [ ] **Step 1: Write the test** `lifecycle.spec.ts`: seeded vendor uploads NDA and credit docs → Legal qualifies → SME creates RFI from bank questions with a deadline and an attachment and submits → Legal approves → SME publishes → vendor asks a clarification, SME answers → vendor saves a draft, submits, gets a confirmation email → Legal approves an addendum → SME sees the response and exports it to CSV → SME closes (and a second RFI is auto-closed by the deadline job using a short deadline). Assertions: RFI number matches `/^RFI-\d{4}-\d{4}$/`, status badges at each step, Mailpit API shows the publish email.
- [ ] **Step 2: Run** `npx playwright test` against the running stack. Expected: FAIL until all pieces are wired, then PASS.
- [ ] **Step 3: Fix** wiring problems found; document run steps, seed users and env vars in `README.md`.
- [ ] **Step 4: Run** the full suites: `cd backend && ./mvnw verify` and `cd frontend && npm test && npx playwright test`. Expected: all PASS.
- [ ] **Step 5: Commit** `test: end-to-end lifecycle and README`.
