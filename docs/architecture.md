# Architecture

FirstRFP is a portal where buyers (SME and Legal staff) issue Requests for Information (RFIs) and vetted suppliers
(vendors) respond. This document describes the system as built; every statement was checked against the code, the Flyway
migrations, `docker-compose.yml` and the configuration files. See also the [documentation index](README.md).

Contents: [1 System context](#1-system-context) - [2 Containers and deployment](#2-containers-and-deployment) -
[3 Backend components](#3-backend-components) - [4 Frontend structure](#4-frontend-structure) -
[5 Key flows](#5-key-flows-sequence-diagrams) - [6 Background jobs](#6-background-jobs) -
[7 Security architecture](#7-security-architecture) - [8 Design evolution](#8-design-evolution)

## 1. System context

```mermaid
flowchart LR
  sme["SME<br/>drafts, publishes and closes RFIs,<br/>answers clarifications"]
  legal["Legal<br/>approves or returns RFIs,<br/>vets vendors"]
  admin["Admin<br/>manages internal users,<br/>question bank"]
  vendor["Vendor<br/>self-registers, uploads vetting<br/>documents, responds to RFIs"]

  portal["FirstRFP portal<br/>React SPA + Spring Boot API<br/>+ PostgreSQL"]

  kc["Keycloak 24<br/>OIDC login, MFA, vendor and<br/>internal user accounts"]
  smtp["SMTP server<br/>Mailpit in dev"]
  clam["ClamAV<br/>clamd virus scanner"]

  sme -->|"browser: HTTPS/HTTP"| portal
  legal --> portal
  admin --> portal
  vendor --> portal
  portal <-->|"OIDC code + PKCE,<br/>JWKS, admin REST API"| kc
  portal -->|"workflow emails"| smtp
  kc -->|"verify-email and set-password mails"| smtp
  portal -->|"INSTREAM scan of every upload"| clam
  smtp -.->|"mail delivered to"| sme
  smtp -.-> legal
  smtp -.-> vendor
```

*Static render: [system-context.png](diagrams/system-context.png)*

| Actor / system | Role in the system |
| --- | --- |
| SME (`sme_role`) | Creates RFIs, builds the questionnaire, submits to Legal, publishes, closes, answers vendor clarifications. |
| Legal (`legal_role`) | Approves or returns RFIs and addenda, vets vendors (qualify / reject / pre-vet), unpublishes clarification answers. |
| Admin (`admin_role`) | Manages internal users and the question bank; read access to RFIs, responses and vendors. |
| Vendor (`vendor_role`) | Self-registers, uploads NDA and credit-check documents, and (once qualified) responds to published RFIs. |
| Keycloak | Identity provider: OIDC login, MFA, account storage; the backend also uses it through a service account. |
| SMTP (Mailpit in dev) | Delivers workflow emails (backend) and verify/set-password emails (Keycloak). |
| ClamAV | Scans every uploaded file before it is stored. |

Details per role: [roles-and-permissions.md](roles-and-permissions.md).

## 2. Containers and deployment

The Docker Compose project is named `rfi-portal`. Infrastructure services start by default; `backend` and `frontend`
carry `profiles: ["app"]` and start with `docker compose -p rfi-portal --profile app up --build -d`.

```mermaid
flowchart TB
  browser["Browser<br/>(SME / Legal / Admin / Vendor)"]

  subgraph host["Docker host - all published ports bound to 127.0.0.1"]
    subgraph net["Compose project rfi-portal - default bridge network"]
      direction TB
      subgraph appprofile["profile: app"]
        fe["frontend<br/>nginx-unprivileged :8080<br/>SPA + /api/ reverse proxy<br/>healthcheck: wget / every 15s"]
        be["backend<br/>Spring Boot 3.5, Java 21 :8080<br/>NOT published<br/>healthcheck: /actuator/health every 15s"]
      end
      kc["keycloak 24.0.5 start-dev :8080<br/>realm rfi, theme firstrfp<br/>data in postgres db keycloak<br/>healthcheck: /health/ready every 10s"]
      kcinit["keycloak-db-init<br/>one-shot, idempotent:<br/>role + database keycloak"]
      pg[("postgres 16 :5432<br/>databases rfi + keycloak<br/>healthcheck: pg_isready every 5s")]
      clam["clamav 1.4.7 :3310<br/>mem_limit 3g<br/>healthcheck: clamdcheck.sh every 30s"]
      mail["mailpit v1.34.0<br/>SMTP :1025, web UI :8025"]
    end
    vup[("volume uploads")]
    vpg[("volume pgdata")]
    vclam[("volume clamdb")]
  end

  browser -->|"127.0.0.1:5173"| fe
  browser -->|"127.0.0.1:8180 login pages, token endpoint"| kc
  browser -.->|"127.0.0.1:8025 mail UI"| mail
  fe -->|"/api/ proxy_pass backend:8080<br/>X-Forwarded-For overwritten"| be
  be -->|"JDBC :5432 db rfi"| pg
  kc -->|"JDBC :5432 db keycloak<br/>users, credentials, sessions config"| pg
  kcinit -->|"CREATE ROLE / DATABASE if missing"| pg
  kcinit -.->|"must complete first"| kc
  be -->|"JWKS + admin API<br/>keycloak:8080"| kc
  be -->|"clamd INSTREAM :3310"| clam
  be -->|"SMTP :1025"| mail
  kc -->|"SMTP :1025"| mail
  be --- vup
  pg --- vpg
  clam --- vclam
```

*Static render: [system-architecture.png](diagrams/system-architecture.png)*

| Service | Image / build | Container port | Published (host) | Volume | Healthcheck |
| --- | --- | --- | --- | --- | --- |
| `frontend` | `frontend/Dockerfile` (node build, then `nginx-unprivileged:1.27-alpine`) | 8080 | `127.0.0.1:5173` | none | `wget http://127.0.0.1:8080/` every 15 s |
| `backend` | `backend/Dockerfile` (Maven + JDK 21, then JRE 21, non-root uid 10001) | 8080 | not published | `uploads` at `/data/uploads` | `curl /actuator/health` every 15 s, 60 s start period |
| `postgres` | `postgres:16` | 5432 | `127.0.0.1:5432` | `pgdata` | `pg_isready` every 5 s |
| `keycloak-db-init` | `postgres:16`, one-shot (`psql -f keycloak/db-init.sql`) | none | not published | bind mount `keycloak/db-init.sql` | exits 0 when done (`service_completed_successfully`) |
| `keycloak` | `quay.io/keycloak/keycloak:24.0.5`, `start-dev --import-realm`, `KC_DB=postgres` | 8080 | `127.0.0.1:8180` | data in the `keycloak` database of the `postgres` service (volume `pgdata`); bind mounts: `keycloak/generated/rfi-realm.json` (import, generated by `scripts/gen-env.sh` from `keycloak/rfi-realm.template.json`), `keycloak/themes/firstrfp` (theme) | `GET /health/ready` over bash `/dev/tcp` every 10 s, 40 s start period |
| `mailpit` | `axllent/mailpit:v1.34.0` | 1025 (SMTP), 8025 (UI) | `127.0.0.1:1025`, `127.0.0.1:8025` | none | none |
| `clamav` | `clamav/clamav:1.4.7`, `mem_limit: 3g` | 3310 | `127.0.0.1:3310` | `clamdb` | `clamdcheck.sh` every 30 s, 6 min start period |

Notes:

- **Network:** no custom networks are declared, so all services share the project's default bridge network and reach
  each other by service name (`postgres`, `keycloak`, `backend`, `clamav`, `mailpit`).
- **Published ports** are all bound to `127.0.0.1`, never the LAN. The API is only reachable through nginx at
  `http://localhost:5173/api/`.
- **Startup order** (`depends_on`): `backend` waits for `postgres` healthy, `keycloak` healthy, `clamav` healthy and
  `mailpit` started; `frontend` waits for `backend` healthy. `keycloak` waits for `mailpit` started, `postgres` healthy and the one-shot `keycloak-db-init` completed successfully. The first ClamAV
  start downloads signatures and can take several minutes, during which uploads return 503.
- **Two Keycloak URLs:** the browser uses `http://localhost:8180` (`KC_HOSTNAME_URL`, so the token `iss` is
  `http://localhost:8180/realms/rfi`); the backend uses `http://keycloak:8080` for signing keys and the admin API.
- **Keycloak data:** Keycloak stores users, credentials and realm settings in its own database `keycloak` (role
  `keycloak`, password `KEYCLOAK_DB_PASSWORD`) on the same Postgres server, so they live in the `pgdata` volume and survive
  `down`/`up` and `--force-recreate`. The data volume may predate Keycloak, and `/docker-entrypoint-initdb.d` only runs on
  an empty volume, so the one-shot `keycloak-db-init` service (idempotent `psql` script `keycloak/db-init.sql`) creates the role and
  database when missing, on every `up`, before Keycloak starts. `--import-realm` skips a realm that already exists: later
  edits of the realm template and `scripts/gen-env.sh --rotate` are applied only by `scripts/reset-keycloak.sh`, which drops
  the `keycloak` database and lets the realm import again (admin-created users are lost). `down -v` also deletes the Keycloak data.
- **Dev without the app profile:** run the backend (`./mvnw spring-boot:run`) and frontend (`npm run dev`, proxies `/api`
  to `localhost:8080`) on the host against the published infrastructure ports.

## 3. Backend components

Spring Boot 3.5.7 on Java 21, one deployable. Packages under `com.rfiportal`:

```mermaid
flowchart TB
  subgraph edge["Cross-cutting"]
    security["security<br/>SecurityConfig, JWT decoder + azp check,<br/>CurrentUser, UserSyncFilter, rate limiter, /api/me"]
    common["common<br/>ApiExceptionAdvice, JsonInput,<br/>NUL filter and Jackson module"]
    audit["audit<br/>AuditService, append-only audit_log"]
    user["user<br/>UserAccount (users), upsert on each request"]
  end

  subgraph core["Domain modules"]
    rfi["rfi<br/>RFI workflow state machine, versions,<br/>addenda, vendor RFI view,<br/>RfiDeadlineJob"]
    bank["bank<br/>question bank (SurveyJS question JSON)"]
    vendor["vendor<br/>profile, vetting documents, qualify/reject/prevet,<br/>self-registration, QualificationExpiryJob"]
    response["response<br/>draft / submit / withdraw, staff view,<br/>CSV + XLSX export"]
    qa["qa<br/>vendor clarifications Q and A"]
    files["files<br/>attachments, UploadScanGate,<br/>ClamAvScanner, local storage cleanup"]
  end

  subgraph integ["Integration"]
    notify["notify<br/>domain events, AFTER_COMMIT listeners,<br/>async mail, EmailTemplates"]
    keycloak["keycloak<br/>KeycloakAdminClient<br/>(service account)"]
    admin["admin<br/>internal user management"]
    retention["retention<br/>RetentionJob (daily)"]
  end

  rfi --> bank
  rfi --> files
  rfi --> vendor
  response --> rfi
  response --> vendor
  response --> files
  qa --> rfi
  qa --> vendor
  qa --> files
  files --> rfi
  files --> vendor
  files --> response
  vendor --> keycloak
  vendor --> files
  admin --> keycloak
  retention --> vendor
  retention --> files

  rfi -. events .-> notify
  response -. events .-> notify
  qa -. events .-> notify
  vendor -. events .-> notify
  notify --> keycloak
  notify --> rfi
  notify --> vendor
  notify --> qa

  rfi --> audit
  response --> audit
  qa --> audit
  vendor --> audit
  files --> audit
  admin --> audit
  retention --> audit
  security --> user
  rfi --> common
  response --> common
  bank --> common
```

*Static render: [backend-components.png](diagrams/backend-components.png)*

| Package | Responsibility |
| --- | --- |
| `security` | Stateless JWT resource server (`SecurityConfig`), azp allow-list, realm-role mapping, `CurrentUser` argument resolver, `/api/me`, registration rate limiter. |
| `user` | `UserAccount` (`users` table) and `UserSyncFilter`, which upserts the local user for every authenticated request. |
| `common` | `ApiExceptionAdvice` (curated error body), `JsonInput` (strict JSON), NUL-character rejection (`NulParameterFilter`, `NulRejectingModule`). |
| `audit` | `AuditService.record(...)`; `audit_log` is append-only (DB triggers). |
| `rfi` | RFI CRUD and survey editing (`RfiService`), the workflow state machine (`RfiWorkflowService`), frozen versions, addenda (`AddendumService`), vendor-facing RFI view, RFI number generator, `RfiDeadlineJob`. |
| `bank` | Question bank of reusable SurveyJS question JSON (soft delete). |
| `vendor` | Vendor profile and documents, vetting actions, self-registration (async), `VendorQualification` check, tax-ID encryption, local document storage, `QualificationExpiryJob`. |
| `response` | Vendor responses (draft / submitted / withdrawn), required-answer check, staff listing, CSV/XLSX export with formula-injection protection. |
| `qa` | Vendor clarification questions and anonymised published answers. |
| `files` | Attachments on RFIs, responses and addenda; the `UploadScanGate` and `ClamAvScanner`; storage cleanup tied to transactions. |
| `notify` | Domain events (`DomainEvents`), AFTER_COMMIT listeners, async mail sending, plain-text `EmailTemplates`. |
| `keycloak` | `KeycloakAdminClient` over the service-account client `rfi-portal-backend`. |
| `admin` | Internal-user management through Keycloak, guarded by an advisory lock and last-admin protection. |
| `retention` | `RetentionJob` (data retention). |

Cross-cutting rules: one transition mechanism per aggregate (an `Action` enum with allowed from-states, applied while
holding a row lock and always audited); the injected `Clock` is the only time source; services return DTOs, never
entities.

## 4. Frontend structure

React 18 + TypeScript SPA built with Vite, React Router 6, TanStack Query, `oidc-client-ts` and SurveyJS
(`survey-core`, `survey-creator-react`).

```mermaid
flowchart TB
  main["main.tsx<br/>ThemeProvider, BrowserRouter, QueryClientProvider"]
  app["App.tsx<br/>AuthProvider + routes"]
  main --> app

  subgraph infra["Infrastructure modules"]
    auth["auth/<br/>AuthProvider, oidc.ts (oidc-client-ts, PKCE,<br/>sessionStorage), RequireRole, loginGuard, roles.ts"]
    apic["api/client.ts<br/>bearer token, ApiError, curated messages,<br/>apiBlob for downloads; api/*.ts per area"]
    theme["theme/ + styles/theme.css<br/>light/dark, firstrfp-theme in localStorage"]
    survey["survey/safeSurvey.ts<br/>createSafeModel: strips staff HTML,<br/>escapes markdown and html questions"]
    layout["layout/Layout.tsx<br/>nav filtered by role"]
  end
  app --> auth
  auth --> apic
  app --> layout
  app --> theme

  subgraph pub["Public routes"]
    home["/ Landing (visitors) or redirect by role"]
    reg["/register"]
    cb["/auth/callback, /auth/silent"]
  end

  subgraph staff["Staff routes (sme_role, legal_role, admin_role)"]
    rfis["/rfis RfiList"]
    rfib["/rfis/:id RfiBuilder<br/>(Survey Creator, workflow, addenda,<br/>attachments, clarifications, audit)"]
    rfir["/rfis/:id/responses RfiResponses<br/>(viewer, CSV/XLSX export)"]
    bankp["/bank QuestionBankPage"]
    vet["/vendors VettingQueue<br/>(legal_role, admin_role)"]
    adm["/admin AdminHome<br/>(admin_role)"]
  end

  subgraph ven["Vendor routes (vendor_role)"]
    vh["/vendor VendorHome"]
    vp["/vendor/profile VendorProfile<br/>(profile, documents)"]
    vl["/vendor/rfis VendorRfiList<br/>(QualifiedOnly)"]
    vr["/vendor/rfis/:id VendorRespond<br/>(QualifiedOnly)"]
    vv["/vendor/responses/:rfiId VendorResponseView"]
  end

  app --> pub
  app --> staff
  app --> ven
  rfib --> survey
  rfir --> survey
  vr --> survey
  vv --> survey
  staff --> apic
  ven --> apic
  pub --> apic
```

*Static render: [frontend-structure.png](diagrams/frontend-structure.png)*

- **auth/**: `AuthProvider` runs the OIDC code flow with PKCE (`response_type=code`, scope `openid profile email`,
  silent renew via `/auth/silent`), keeps tokens in `sessionStorage` only, loads `/api/me` for the roles, and uses a loop
  guard (`loginGuard.ts`) that allows one login redirect per 30 s. `RequireRole` guards routes; landing page per role is
  Legal and SME `/rfis`, Admin `/admin`, Vendor `/vendor`.
- **Public entry (`/`):** a visitor without a session sees the public `Landing` page (branding, how it works, **Sign in**,
  **Register your company as a supplier** linking to `/register`) and is not redirected. While the session is being resolved
  only a loading message is shown (no flash of the landing page); a signed-in user is redirected by role. Protected routes
  keep auto-login (`RequireRole`) and return the user to the requested page. `/register` links back to the landing page and to
  Sign in. The Keycloak login page (theme override `login.ftl`) also links "New supplier? Register your company" to
  `<SPA client baseUrl>/register`.
- **api/client.ts**: attaches the bearer token, turns error bodies into `ApiError` (using the server's curated
  `message`), refuses non-relative paths, and offers `apiBlob` for authenticated downloads (token never in a URL).
- **survey/safeSurvey.ts**: `createSafeModel` is the only way a SurveyJS `Model` is built from staff-authored JSON: it
  removes survey-level HTML (`completedHtml` etc.) and escapes markdown text and html-question content.
- **theme/**: light/dark with the choice stored under `firstrfp-theme`; `public/theme-init.js` applies it before first paint.
- **Pages by role:** see the diagram. Vendor routes `/vendor/rfis*` additionally use `QualifiedOnly`, which redirects
  to `/vendor` unless the profile is actively qualified.

## 5. Key flows (sequence diagrams)

### 5.1 Login: PKCE, conditional TOTP and token validation

```mermaid
sequenceDiagram
  autonumber
  actor U as User
  participant SPA as SPA (oidc-client-ts)
  participant KC as Keycloak (browser URL :8180)
  participant NG as nginx (/api/)
  participant API as Backend
  participant JW as Keycloak JWKS (internal URL keycloak:8080)
  participant DB as PostgreSQL

  U->>SPA: open protected route
  SPA->>KC: authorize request: response_type=code, code_challenge (S256, PKCE), scope openid profile email
  KC->>U: login form (browser-role-otp flow)
  U->>KC: username and password
  alt user holds sme_role, legal_role or admin_role
    KC->>U: TOTP form (or CONFIGURE_TOTP enrolment on first login)
    U->>KC: one-time code
  else vendor_role only
    Note over KC: no OTP step
  end
  KC-->>SPA: redirect /auth/callback?code=...
  SPA->>KC: token request with code_verifier
  KC-->>SPA: access token (5 min lifespan) and id token, renewed silently via /auth/silent
  Note over SPA: tokens kept in sessionStorage only
  SPA->>NG: GET /api/me with Authorization Bearer
  NG->>API: proxy
  API->>JW: fetch signing keys (cached), only when KEYCLOAK_JWK_SET_URI is set
  API->>API: verify RS256 signature, iss equals KEYCLOAK_ISSUER_URI, exp/nbf, azp in rfi.security.allowed-azp
  API->>API: map realm_access.roles to ROLE_SME_ROLE, ROLE_LEGAL_ROLE, ...
  API->>DB: UserSyncFilter upserts users row by keycloak_sub (updates email)
  API->>API: method security, @PreAuthorize
  API-->>SPA: 200 userId, email, roles
  SPA->>SPA: landingFor(roles): legal and sme /rfis, admin /admin, vendor /vendor
  Note over API,SPA: invalid or foreign-client token gives 401, SPA loop guard allows one login redirect per 30 s
```

*Static render: [seq-login.png](diagrams/seq-login.png)*

The backend validates the token itself (RS256 only): `iss` must equal `KEYCLOAK_ISSUER_URI` (the browser-facing URL)
even when the signing keys are fetched from the internal `KEYCLOAK_JWK_SET_URI`; the `azp` claim must be in
`RFI_ALLOWED_AZP` (default `rfi-portal-spa`), so tokens of `admin-cli` or the service account are rejected.

### 5.2 Vendor self-registration

```mermaid
sequenceDiagram
  autonumber
  actor V as Visitor
  participant SPA as SPA /register
  participant API as Backend (rate limiter, controller)
  participant Q as registration executor (pool 2, queue 50)
  participant KC as Keycloak admin API
  participant DB as PostgreSQL
  participant M as Mailpit (SMTP)

  V->>SPA: fill company, owners, authority contact
  SPA->>API: POST /api/public/vendor-registration
  alt more than 5 requests per hour from this IP
    API-->>SPA: 429 too_many_requests + Retry-After
  else invalid body
    API-->>SPA: 400 validation_failed + field names
  else queue full
    API-->>SPA: 503 temporarily unavailable
  else accepted
    API->>Q: enqueue work
    API-->>SPA: 202 constant message (same for every outcome)
  end
  Note over Q: per-email striped lock, runs asynchronously
  Q->>DB: tax id hash already registered?
  alt duplicate tax id
    Q->>Q: log and stop (nothing visible to the caller)
  else local users row exists for the email
    opt Keycloak user still has pending actions and is older than resend-min-age (1 m)
      Q->>KC: execute-actions-email again
    end
  else Keycloak user exists and is not a deletable orphan
    Q->>Q: log and stop
  else proceed
    opt orphan: pending actions, vendor_role only, no local row, older than 24 h
      Q->>KC: delete the orphaned user
    end
    Q->>KC: create user (VERIFY_EMAIL, UPDATE_PASSWORD) and map vendor_role
    Q->>DB: one transaction: users, vendors (tax id AES-GCM + HMAC hash), owners
    alt DB write fails
      Q->>KC: delete the just-created user (compensation)
    else ok
      Q->>KC: execute-actions-email (link lifespan 24 h)
      KC->>M: verify email and set password message
    end
  end
```

*Static render: [seq-vendor-registration.png](diagrams/seq-vendor-registration.png)*

The HTTP answer is the same constant 202 for every accepted request regardless of outcome (duplicate tax ID,
existing email, success), so the endpoint reveals nothing about existing accounts. Failures are compensated and logged.

### 5.3 RFI publish and vendor notification

```mermaid
sequenceDiagram
  autonumber
  actor SME as SME (owner)
  participant API as RfiWorkflowService
  participant DB as PostgreSQL
  participant EV as Spring event bus
  participant NS as NotificationService
  participant EX as notify executor (pool 2, queue 200)
  participant SMTP as SMTP

  SME->>API: POST /api/rfis/{id}/publish
  API->>DB: BEGIN, SELECT rfis FOR UPDATE
  API->>API: owner check, Action PUBLISH requires status APPROVED, closeAt in the future
  API->>DB: status=PUBLISHED, published_at, audit_log RFI_PUBLISHED
  API->>EV: publishEvent(RfiPublished)
  API->>DB: COMMIT
  EV-->>NS: AFTER_COMMIT listener on(RfiPublished)
  NS->>EX: dispatch (never blocks the request)
  API-->>SME: 200 RFI (PUBLISHED)
  EX->>DB: load RFI, select emails of actively QUALIFIED vendors
  loop each distinct recipient
    EX->>SMTP: one message "[RFI Portal] RFI-yyyy-nnnn published and open for responses: title"
    Note over EX,SMTP: a failed recipient is logged and skipped, the rest still go out
  end
```

*Static render: [seq-rfi-publish.png](diagrams/seq-rfi-publish.png)*

Domain events are published inside the transaction; `NotificationService` listens with
`@TransactionalEventListener(AFTER_COMMIT)` and hands the work to a small executor, so a rolled-back change never sends
mail and a slow SMTP server never blocks a request. See [events-jobs-and-emails.md](events-jobs-and-emails.md).

### 5.4 Response submit and confirmation

```mermaid
sequenceDiagram
  autonumber
  actor V as Qualified vendor
  participant API as ResponseService
  participant DB as PostgreSQL
  participant EV as Spring event bus
  participant NS as NotificationService
  participant SMTP as SMTP

  V->>API: PUT /api/vendor/rfis/{id}/response (draft answers)
  API->>DB: lock vendor row, check actively qualified, lock RFI row
  API->>API: RFI must be PUBLISHED and closeAt in the future, strict JSON, file answers only attachment:uuid refs of own uploads
  API->>DB: upsert draft_json (version = latest approved rfi_versions row), audit
  V->>API: POST /api/vendor/rfis/{id}/response/submit
  API->>DB: lock vendor, lock RFI, re-check deadline
  API->>API: RequiredAnswers.missing(frozen survey, draft) else 400
  API->>DB: submitted_json = draft_json, status SUBMITTED, audit RESPONSE_SUBMITTED
  API->>EV: publishEvent(ResponseSubmitted, firstSubmission)
  API->>DB: COMMIT
  EV-->>NS: AFTER_COMMIT
  API-->>V: 200 response (SUBMITTED)
  NS->>SMTP: confirmation to vendor with stored submission time
  opt firstSubmission
    NS->>SMTP: "received a new vendor response" to RFI creator
  end
```

*Static render: [seq-response-submit.png](diagrams/seq-response-submit.png)*

### 5.5 File upload with virus scan before store

```mermaid
sequenceDiagram
  autonumber
  actor U as Uploader
  participant NG as nginx (30 MB body limit, streaming)
  participant API as AttachmentService
  participant GATE as UploadScanGate
  participant CL as ClamAV clamd :3310
  participant ST as Storage (uploads volume)
  participant DB as PostgreSQL

  U->>NG: POST multipart file
  NG->>API: proxy (request buffering off)
  API->>DB: cheap pre-check of permission and state (no locks)
  API->>API: AttachmentRules: size, extension, declared type, magic bytes (OOXML zip sanity, CSV text)
  API->>GATE: requireClean(file)
  GATE->>CL: zINSTREAM chunks
  alt stream: OK
    CL-->>GATE: CLEAN
  else signature FOUND
    CL-->>GATE: INFECTED
    GATE-->>U: 400 rejected because it contains malware
  else refused, timeout, over StreamMaxLength
    CL-->>GATE: UNAVAILABLE
    GATE-->>U: 503 scanning temporarily unavailable (fail closed)
  end
  Note over API,DB: only after CLEAN: short transaction
  API->>DB: lock rows (RFI, vendor), re-check permission, state and quotas
  API->>ST: save under server-generated UUID name
  API->>DB: insert attachments row + audit ATTACHMENT_UPLOADED
  Note over API,ST: file deleted if the transaction rolls back
  API-->>U: 201 metadata
```

*Static render: [seq-file-upload.png](diagrams/seq-file-upload.png)*

Vendor vetting documents (`POST /api/vendor/documents`, 10 MB, PDF/PNG/JPEG) pass through the same `UploadScanGate`.

## 6. Background jobs

```mermaid
flowchart LR
  subgraph sched["Spring @Scheduled triggers (fixedDelay)"]
    s1["RfiDeadlineScheduler<br/>rfi.deadline.job-interval = 60s"]
    s2["QualificationExpiryScheduler<br/>rfi.vendor.expiry-job-interval = 6h"]
    s3["RetentionScheduler<br/>rfi.retention.job-interval = 24h<br/>initial-delay 5m"]
  end

  subgraph jobs["Jobs: one outer transaction holds pg_try_advisory_xact_lock, each item runs REQUIRES_NEW"]
    j1["RfiDeadlineJob<br/>lock key 7154002"]
    j2["QualificationExpiryJob<br/>lock key 7154003"]
    j3["RetentionJob<br/>lock key 7154004"]
  end

  s1 --> j1
  s2 --> j2
  s3 --> j3

  j1 --> a1["1. close PUBLISHED RFIs with close_at in the past<br/>(same CLOSE transition, system actor) and emit RfiClosed"]
  j1 --> a2["2. RFIs closing within 3 days: insert reminder_log rows (3D or 1D)<br/>for vendors without a SUBMITTED response, emit DeadlineReminders"]
  j2 --> b1["1. QUALIFIED vendors past qualified_until become EXPIRED<br/>and emit VendorExpired"]
  j2 --> b2["2. QUALIFIED vendors expiring within 30 days, not yet warned:<br/>set expiry_warning_sent_at, emit QualificationExpiring<br/>and one QualificationsExpiring batch for Legal"]
  j3 --> c1["1. delete documents and unreferenced response files of vendors<br/>REJECTED longer than 2 years"]
  j3 --> c2["2. flag CLOSED RFIs older than 7 years purge_eligible (never deletes)"]
  j3 --> c3["3. sweep RESPONSE attachments older than 30 days that no answer references"]
```

*Static render: [background-jobs.png](diagrams/background-jobs.png)*

| Job | Schedule property (default) | Advisory lock key | What it does |
| --- | --- | --- | --- |
| `RfiDeadlineJob` | `rfi.deadline.job-interval` (60s); `rfi.deadline.enabled` (true) | 7154002 | Closes PUBLISHED RFIs whose `close_at` passed; sends 3-day and 1-day reminders. |
| `QualificationExpiryJob` | `rfi.vendor.expiry-job-interval` (6h); `rfi.vendor.expiry-enabled` (true) | 7154003 | Expires QUALIFIED vendors past `qualified_until`; warns 30 days ahead (once). |
| `RetentionJob` | `rfi.retention.job-interval` (24h), `rfi.retention.initial-delay` (5m); `rfi.retention.enabled` (true) | 7154004 | Purges documents of long-rejected vendors, flags old closed RFIs, sweeps orphan response files. |

Pattern for all three: the outer transaction takes `pg_try_advisory_xact_lock(key)` (another instance running means
this run does nothing); every item is processed in its own `REQUIRES_NEW` transaction so one failure cannot block
others; all are idempotent and use the injected `Clock`. Lock key 7154001 is used by `AdminUserService` to serialise
admin mutations. Details: [events-jobs-and-emails.md](events-jobs-and-emails.md).

## 7. Security architecture

```mermaid
flowchart TB
  req["Request from browser"]
  subgraph L1["1. Edge: nginx (SPA responses)"]
    n1["CSP script-src self, X-Frame-Options DENY, nosniff,<br/>Referrer-Policy no-referrer, Permissions-Policy<br/>index.html never cached, server_tokens off"]
    n2["/api/ proxy: X-Forwarded-For overwritten, 30 MB body limit,<br/>/actuator/ returns 404 on the public port"]
  end
  subgraph L2["2. Servlet and Spring Security chain"]
    f1["NulParameterFilter: 400 on U+0000 in query or form parameters"]
    f2["CORS allow-list (no credentials), stateless, CSRF off (bearer tokens only)"]
    f3["Resource server: RS256 only, iss, exp/nbf, azp allow-list"]
    f4["Role mapping realm_access.roles to ROLE_*, UserSyncFilter"]
    f5["URL rules: /api/admin/** needs ADMIN_ROLE, registration POST is public,<br/>everything else authenticated"]
    f6["API response headers: CSP default-src none, nosniff, DENY, no-store"]
  end
  subgraph L3["3. Application"]
    m1["@PreAuthorize per endpoint (method security)"]
    m2["Service checks: ownership, state machine under row locks,<br/>vendor actively qualified, 404 instead of 403 for hidden data"]
    m3["Strict input: DTO validation, NulRejectingModule, JsonInput<br/>(no duplicate keys, bounded size and depth, no NUL)"]
    m4["Rate limits: registration per IP, clarification asks per vendor"]
    m5["Uploads: type, size and signature checks, ClamAV fail closed"]
    m6["Curated errors: status, error, message, path"]
  end
  subgraph L4["4. Data"]
    d1["Tax ID AES-256-GCM at rest + HMAC hash + last4 only in API"]
    d2["audit_log append-only (triggers block UPDATE, DELETE, TRUNCATE)"]
    d3["Retention job: purge rejected-vendor documents, flag old RFIs"]
  end
  subgraph L5["5. Identity: Keycloak"]
    k1["MFA TOTP for sme_role, legal_role, admin_role"]
    k2["Brute-force lockout, 12-character password policy, 5 min access tokens"]
    k3["Direct grants disabled, PKCE S256 for the SPA client"]
  end
  req --> L1 --> L2 --> L3 --> L4
  L5 -. issues tokens validated in L2 .-> L2
```

*Static render: [security-layers.png](diagrams/security-layers.png)*

| Layer | Controls |
| --- | --- |
| nginx (SPA) | `Content-Security-Policy` (`script-src 'self'`, `style-src 'self' 'unsafe-inline'`, Keycloak origin allowed for connect/frame/form), `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy: no-referrer`, `Permissions-Policy`; `index.html` is `no-store`, hashed assets immutable; `/actuator/` returns 404; `X-Forwarded-For` overwritten; 30 MB body limit. |
| Backend headers / CORS | API responses: `CSP default-src 'none'; frame-ancestors 'none'`, `nosniff`, `DENY`, `no-referrer`, `Permissions-Policy`, cache-control no-store, HSTS only on secure requests. CORS: allow-list from `rfi.cors.allowed-origins` (default: origin of `rfi.public-base-url`), methods GET/POST/PUT/DELETE/OPTIONS, no credentials. |
| JWT validation | Resource server, RS256 only, issuer + timestamps + `azp` allow-list, JWKS fetch timeouts 2 s / 5 s; identity provider need not be up at startup. |
| Method security | `@EnableMethodSecurity`; every endpoint has `@PreAuthorize`; URL rules protect `/api/admin/**`. Services re-check ownership and state. |
| Input strictness | Bean validation on DTOs; `NulRejectingModule` (JSON strings/keys) and `NulParameterFilter` (query/form) reject U+0000 with 400; `JsonInput` for free-form JSON (no duplicate keys, no trailing tokens, bounded size and depth). |
| Rate limits | Registration: 5 requests per hour per client IP (429 + `Retry-After`); clarifications: 5 asks per minute and 20 per RFI per vendor. In memory, per JVM. |
| Uploads | Extension, declared type and magic bytes must agree; ClamAV scan fails closed; server-generated storage names. |
| Audit | `audit_log` append-only via triggers (V8); every state change records actor and detail; system actions have a null actor with `"actor":"system"`. |
| MFA | Keycloak flow `browser-role-otp`: TOTP required for `sme_role`, `legal_role`, `admin_role`; vendors password only. |
| Data protection | Tax ID AES-256-GCM at rest + HMAC hash for uniqueness; API exposes only the last 4 characters. |
| Retention | Daily `RetentionJob`. |

## 8. Design evolution

Differences between the original design/plan (`docs/superpowers/`) and the code as built:

- **Response storage:** the design had one answers document; V4 split it into `draft_json` and `submitted_json` and added
  the `WITHDRAWN` status, so staff only ever see the last submitted version.
- **Vendor profile:** grew from a JSON blob into structured columns (entity type, DUNS, NAICS, authority contact,
  owners table); the tax ID is encrypted (AES-GCM) with a keyed hash for duplicate detection.
- **Vendor lifecycle:** `EXPIRED` status, `qualified_until`, 30-day warning and lazy expiry on document upload were
  added (V7); `PREVET` is allowed from every state; `rejected_at` supports retention (V8).
- **Registration:** constant asynchronous 202, per-IP rate limit, orphan-account recovery and compensation of the
  Keycloak user were added beyond "create the account and email a link".
- **Token validation:** `azp` allow-list and a separate JWKS URI (internal vs browser-facing issuer) were added for the
  container deployment; direct grants are disabled in the realm.
- **MFA** is implemented as a custom role-conditional browser flow, not Keycloak's default conditional OTP.
- **Admin role:** the design said "override"; the code gives Admin user management, question-bank maintenance,
  pre-vetting and read access, but no workflow overrides.
- **Staff visibility:** all staff can read all RFIs and responses (as the design's open-question decisions said); edits
  and workflow actions are owner-SME or Legal only. Legal can also edit during `LEGAL_REVIEW`; the owner cannot.
- **Reminders** use a `reminder_log` table so each (RFI, vendor, kind) is sent once, and an extension clears the log.
- **Addenda and clarifications** are full state machines with their own tables (V5, V6); clarification asks are limited
  per vendor and per minute.
- **Attachments** are one polymorphic table (`RFI`, `RESPONSE`, `ADDENDUM`) with a mandatory ClamAV gate that fails closed.
- **Audit log** is append-only at the database level (V8).
- **Retention:** closed RFIs are only flagged `purge_eligible`; nothing is deleted automatically in v1.
- **Internal user management** is done through the Keycloak admin API with a service account, with last-admin protection
  and session termination on role or enabled changes.
