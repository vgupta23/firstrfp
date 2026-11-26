# RFI Portal: Build Time Report

_Generated 2026-11-26T14:50:03-06:00 by `gen_build_report.py` from git history and `task-metrics.json`._

## Summary

| Measure | Value |
|---|---|
| Brainstorming + design + plan (session start approx. 15:15 to plan commit 15:53, 2026-11-25) | 38m 41s (start time approximate) |
| Build wall-clock (plan commit to last task commit 2026-11-26 14:46) | 22h 52m |
| Minus user pause(s) | 5h 18m |
| **Build time excluding pauses** | **17h 34m** |
| Tasks completed | 33 of 33 |
| Tasks with fix rounds after review | 19 of 33 (total fix rounds: 22) |
| Spans flagged as containing idle/sleep time (> 90 min) | T21 (2h 22m), T22 (7h 45m) |

## Per-task time

Time per task = last commit of the task minus the last commit of the previous task in build order. It covers implementation, independent review and all fix rounds. Tasks are listed in build order (T8A before T8, T17-T24 before T16/T25).

| Task | Name | Commits | Fix rounds | Last commit | Elapsed (raw) | Pause removed | **Elapsed (net)** | Tests at completion |
|---|---|---|---|---|---|---|---|---|
| T1 | Project scaffold and local environment | 1 | 0 | 11-25 15:56 | 2m 26s | - | **2m 26s** | 7 backend |
| T2 | Authentication, roles, user sync, schema | 2 | 1 | 11-25 15:59 | 3m 49s | - | **3m 49s** | 10 backend |
| T3 | Audit service | 2 | 1 | 11-25 16:02 | 2m 42s | - | **2m 42s** | 12 backend |
| T4 | RFI creation and unique RFI IDs | 1 | 0 | 11-25 16:05 | 2m 31s | - | **2m 31s** | 19 backend |
| T5 | Question bank | 1 | 0 | 11-25 16:07 | 2m 21s | - | **2m 21s** | 29 backend |
| T6 | Editing an RFI questionnaire | 2 | 1 | 11-25 16:11 | 4m 06s | - | **4m 06s** | 50 backend |
| T7 | RFI workflow, versions and vendor visibility | 2 | 1 | 11-25 16:17 | 5m 53s | - | **5m 53s** | 70 backend |
| T8A | Vendor self-registration (Keycloak) | 3 | 2 | 11-25 16:38 | 20m 40s | - | **20m 40s** | 105 backend + real-Keycloak IT |
| T8 | Vendor documents and vetting | 1 | 0 | 11-25 16:43 | 5m 24s | - | **5m 24s** | 141 backend |
| T9 | Vendor responses | 3 | 2 | 11-25 16:52 | 9m 17s | - | **9m 17s** | 154 backend |
| T10 | Email notifications | 2 | 1 | 11-25 17:10 | 17m 20s | - | **17m 20s** | 177 backend |
| T11 | Frontend scaffold, OIDC login, role guard | 2 | 1 | 11-25 17:17 | 7m 16s | - | **7m 16s** | 49 frontend |
| T12 | RFI list and builder (SurveyJS Creator) | 3 | 2 | 11-25 17:27 | 10m 23s | - | **10m 23s** | 83 frontend |
| T13 | Responses and audit timeline views | 2 | 0 | 11-25 17:32 | 4m 34s | - | **4m 34s** | 97 frontend / 178 backend |
| T14 | Vendor portal | 3 | 1 | 11-25 17:45 | 12m 57s | - | **12m 57s** | 148 frontend / 185 backend |
| T15 | Vetting queue, question bank page, admin users | 4 | 1 | 11-25 17:58 | 13m 34s | - | **13m 34s** | 171 frontend / 202 backend |
| T17 | Deadlines, auto-close and reminders | 3 | 1 | 11-25 18:11 | 12m 46s | - | **12m 46s** | 180 frontend / 217 backend |
| T18 | Attachments and virus scanning | 4 | 1 | 11-25 18:36 | 24m 52s | - | **24m 52s** | 220 frontend / 260 backend + real ClamAV EICAR |
| T19 | Response drafts, submit, withdraw | 2 | 0 | 11-25 18:48 | 11m 56s | - | **11m 56s** | 228 frontend / 276 backend |
| T20 | RFI addenda | 2 | 0 | 11-25 19:01 | 12m 58s | - | **12m 58s** | 255 frontend / 302 backend |
| T21 | Vendor clarification Q&A | 4 | 1 | 11-26 00:40 | 5h 39m | 3h 17m | **2h 22m** ⚠ | 279 frontend / 333 backend |
| T22 | Vendor qualification expiry | 2 | 0 | 11-26 08:26 | 7h 45m | - | **7h 45m** ⚠ | 290 frontend / 351 backend |
| T23 | Security hardening and retention | 5 | 1 | 11-26 08:55 | 29m 37s | - | **29m 37s** | 293 frontend / 401 backend / 12 real-Keycloak ITs |
| T24 | Response export (CSV/Excel) | 4 | 1 | 11-26 09:12 | 16m 26s | - | **16m 26s** | 298 frontend / 430 backend |
| T25 | Deploy: Dockerfiles, compose app profile, Docker Desktop run | 3 | 1 | 11-26 09:50 | 38m 37s | - | **38m 37s** | 450 backend; live stack verification |
| T26 | FirstRFP branding, blue theme and light/dark mode (user request) | 4 | 1 | 11-26 10:34 | 44m 06s | - | **44m 06s** | 388 frontend |
| T27 | Keycloak login theme (user request) | 2 | 0 | 11-26 10:47 | 12m 42s | - | **12m 42s** | 457 frontend / 451 backend / realm IT 9 |
| T28 | Architecture diagrams and documentation (user request) | 4 | 0 | 11-26 13:33 | 2h 46m | 2h 01m | **45m 17s** | docs verified against code by an independent review (65 endpoints, 38 transitions, 14 tables, 40+ settings) |
| T16 | End-to-end browser test (Playwright) against the deployed stack, and docs | 3 | 0 | 11-26 13:37 | 3m 49s | - | **3m 49s** | 16/16 Playwright scenarios green (verified independently, 2.2 min) |
| T29 | Scrub dev credentials and personal email from repo and history (user request) | 2 | 0 | 11-26 13:57 | 19m 54s | - | **19m 54s** | e2e 16/16, backend 452, keycloak ITs 12/12, frontend 457 |
| T30 | Beginner install playbook and third-party licensing notes (user request) | 2 | 0 | 11-26 14:14 | 16m 58s | - | **16m 58s** | docs verified against a fresh clone (compose config + image build), gitleaks clean |
| T31 | Keycloak data in Postgres, public landing page and register link (user request) | 5 | 1 | 11-26 14:40 | 26m 13s | - | **26m 13s** | e2e 21/21, vitest 511, backend ComposeConfigTest |
| T32 | Warm orange accent for the light theme (user request) | 3 | 0 | 11-26 14:46 | 5m 16s | - | **5m 16s** | vitest 511, e2e 21/21, dark theme block byte-identical |

⚠ = the span is longer than 90 minutes after removing the known pause; it most likely includes time the machine was asleep or heavily loaded (for example the harness reported about 4.2 hours for the Task 22 implementer overnight). Treat those rows as upper bounds.

## What the reviews found (per task)

- **T1 Project scaffold and local environment** (0 fix rounds): Review clean; minors carried forward.
- **T2 Authentication, roles, user sync, schema** (1 fix round): Fixed invalid vendor status default; non-map realm_access gave 500.
- **T3 Audit service** (1 fix round): History ordering made deterministic (seq column).
- **T4 RFI creation and unique RFI IDs** (0 fix rounds): 20-way concurrent numbering test.
- **T6 Editing an RFI questionnaire** (1 fix round): Fixed question-promotion data leak between SMEs and root-level duplicate-name gap.
- **T7 RFI workflow, versions and vendor visibility** (1 fix round): Fixed submit-from-APPROVED bug and false audit entry; single transition mechanism.
- **T8A Vendor self-registration (Keycloak)** (2 fix rounds): Reviews found: vendor role never assigned, rate-limit bypass, timing oracle, orphan-cleanup race.
- **T9 Vendor responses** (2 fix rounds): Strict JSON input (trailing tokens, duplicate keys, NUL).
- **T10 Email notifications** (1 fix round): SMTP timeouts; recipient-safe logging.
- **T11 Frontend scaffold, OIDC login, role guard** (1 fix round): Login redirect loop guard; /vendors roles.
- **T12 RFI list and builder (SurveyJS Creator)** (2 fix rounds): createSafeModel; completedHtml placeholder injection closed.
- **T14 Vendor portal** (1 fix round): Vendor history endpoint; curated error bodies.
- **T15 Vetting queue, question bank page, admin users** (1 fix round): Admin lock-out guard (last admin, live caller check, session logout).
- **T17 Deadlines, auto-close and reminders** (1 fix round): Reminders batched so queue overflow cannot lose them.
- **T18 Attachments and virus scanning** (1 fix round): Duplicate-upload handler stacking; vendor delete to free quota.
- **T21 Vendor clarification Q&A** (1 fix round): Global NUL-character rejection added; fix round spanned the user pause.
- **T22 Vendor qualification expiry** (0 fix rounds): Implementer ran about 4.2 h of harness-reported time (machine under load / asleep overnight).
- **T23 Security hardening and retention** (1 fix round): Review found MFA bypass via admin-cli direct grant.
- **T24 Response export (CSV/Excel)** (1 fix round): Review found a formula-injection bypass in the export sanitiser (invisible characters hid a leading '='); fixed with round-trip tests on the real CSV/XLSX bytes.
- **T25 Deploy: Dockerfiles, compose app profile, Docker Desktop run** (1 fix round): Deployed full stack to Docker Desktop (6 healthy services). Review found a rate-limit bypass via a spoofable forwarded-address header and services published on all network interfaces; both fixed.
- **T26 FirstRFP branding, blue theme and light/dark mode (user request)** (1 fix round): FirstRFP branding, blue theme, light/dark mode, dune logo. Review found double logo, contradictory toggle announcement, form-designer isolation and wordmark announced twice; all fixed and verified with authenticated screenshots from real logins.
- **T27 Keycloak login theme (user request)** (0 fix rounds): Keycloak login theme (light/dark by OS preference); verified with real logins and screenshots.
- **T28 Architecture diagrams and documentation (user request)** (0 fix rounds): Review found only five wording corrections, applied. Ran concurrently with Task 16, so the elapsed times of T28 and T16 overlap and are not additive.
- **T16 End-to-end browser test (Playwright) against the deployed stack, and docs** (0 fix rounds): Full lifecycle against the deployed stack: registration via emailed link, virus-scanned uploads, vetting, authoring/approval, responses, export, clarifications, addendum, deadline auto-close, admin, security checks. No app bugs found. Third-party SurveyJS Creator console error allow-listed.
- **T29 Scrub dev credentials and personal email from repo and history (user request)** (0 fix rounds): Per-install generated secrets replace all committed defaults; git history rewritten afterwards (old values redacted, author email replaced by the GitHub noreply address).
- **T30 Beginner install playbook and third-party licensing notes (user request)** (0 fix rounds): Playbook, troubleshooting, licensing table (SurveyJS Creator commercial, Mailpit MIT, ClamAV GPL-2.0, ...).
- **T31 Keycloak data in Postgres, public landing page and register link (user request)** (1 fix round): Persistence proven by recreating Keycloak; review found the login loop guard swallowed deliberate sign-in clicks; fixed.
- **T32 Warm orange accent for the light theme (user request)** (0 fix rounds): Orange used sparingly (nav, tab, chips, secondary CTA, hero sun); dark unchanged.

## Method and caveats

- Clock source: git author timestamps of each task's commits (local time, CST). Fix-round commits are included, so a task's time includes review and rework.
- Subagents ran one at a time (no parallel implementers), so wall-clock is also the sum of agent working time plus the controller's own coordination time.
- The user paused the build once (19:20 to 22:37 on 2026-11-25) because of a session token limit. That window is subtracted.
- Idle/sleep time cannot be separated from work using commit times alone; flagged rows are upper bounds.
- Token usage was not tracked per task.
