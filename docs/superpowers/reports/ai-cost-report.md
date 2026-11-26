# FirstRFP: AI Build Cost Report

Prepared 2026-11-26 for the review of AI spend on the FirstRFP portal build (repo `vgupta23/firstrfp`). Every figure below was computed from the recorded token usage of the actual build sessions, priced at Anthropic's published API list prices. Nothing is estimated except where labelled.

## 1. Summary

| Measure | Value |
|---|---|
| **Total AI cost at API list price** | **$125.05** |
| Subagent work (86 agents: implementers and reviewers) | $80.98 (65%) |
| Coordinating session (planning, dispatch, review rulings, docs, deploys) | $44.07 (35%) |
| Tasks delivered | 33 of 33, 22 fix rounds across 19 tasks, all reviewed independently |
| Net build time (pauses removed) | 17h 34m, plus 38m brainstorming and planning |
| Cost per delivered task | $3.79 |
| Cost per line of delivered, tested code (about 32,900 non-blank lines) | $3.80 per 1,000 lines |

**What was delivered:** a complete supplier-RFI portal: RFI lifecycle with question bank and Legal approval, supplier self-registration and vetting, responses with drafts, submit and withdraw, attachments with virus scanning, addenda, clarification Q&A, deadlines and reminders, e-mail notifications, MFA for internal users, audit log, CSV/Excel export, a themed UI (light and dark), a themed login page, a Docker deployment, architecture diagrams and full documentation. Delivered with about 14,300 lines of automated tests (43% of all code) and security reviews on every task.

| Code and docs delivered | Files | Non-blank lines |
|---|---:|---:|
| Backend production code (Java) | 107 | 7,920 |
| Backend tests | 54 | 8,985 |
| Database migrations (SQL) | 8 | 215 |
| Frontend production code (TS/TSX/CSS) | 68 | 5,936 |
| Frontend unit tests | 30 | 4,419 |
| End-to-end tests | 13 | 936 |
| Infrastructure and config | 17 | 2,003 |
| Documentation (Markdown) | 14 | 2,455 |
| **Total** | **311** | **32,869** |

Also: 100 commits, 17 architecture diagrams, 8 database migrations, 65 documented API endpoints. Test counts at the last run: about 443 backend, 511 frontend unit, 21 end-to-end.

## 2. Tokens used

| | Output tokens | New input tokens (incl. cache writes) | Cache-read tokens | Model calls |
|---|---:|---:|---:|---:|
| Subagents (86) | 2,124,143 | 13,204,860 | 190,418,975 | 1,809 |
| Coordinating session | 483,816 | 4,518,591 | 222,979,275 | 456 |
| **Total** | **2,607,959** | **17,723,451** | **413,398,250** | **2,265** |

Cache-read tokens are context re-read on later turns. They dominate the raw count (more than 400 million) but are billed at 5% of the normal input price, so the raw total overstates cost. Output plus new input is the better measure of real work: about 20.3 million tokens.

## 3. Cost by role

| Role | Agents | Model calls | Output tokens | Cost | Share |
|---|---:|---:|---:|---:|---:|
| Implementers (write code and tests) | 33 | 1,325 | 1,601,919 | $55.10 | 44% |
| Task reviewers (spec and security review) | 28 | 276 | 280,184 | $16.78 | 13% |
| Fix-round re-reviewers | 22 | 155 | 215,090 | $7.60 | 6% |
| Documentation accuracy review | 2 | 51 | 24,616 | $1.42 | 1% |
| Other (price lookup) | 1 | 2 | 2,334 | $0.08 | 0% |
| Coordinating session | 1 | 456 | 483,816 | $44.07 | 35% |
| **Total** | | | | **$125.05** | |

Independent review (reviewers and re-reviewers) cost **$25.80**, or 21% of the total. It found real defects that were fixed before release, for example a data leak in question promotion, an authorisation bypass through a second Keycloak client, injection through survey text, an admin lockout, and lost reminder e-mails. See section 6.

## 4. Cost by task

Subagent cost only (the coordinating session is not attributable to a task).

| Task | What | Implementer | Review | Re-review | Task total | Output tokens | Model calls |
|---|---|---:|---:|---:|---:|---:|---:|
| T1 | Project scaffold and local environment | $0.26 | $0.15 | $0.00 | **$0.41** | 13,641 | 14 |
| T2 | Authentication, roles, user sync, schema | $0.27 | $0.14 | $0.01 | **$0.42** | 26,077 | 18 |
| T3 | Audit service | $0.15 | $0.09 | $0.01 | **$0.25** | 17,341 | 14 |
| T4 | RFI creation and unique RFI IDs | $0.24 | $0.15 | $0.00 | **$0.40** | 15,385 | 13 |
| T5 | Question bank | $0.22 | $0.13 | $0.00 | **$0.36** | 13,963 | 12 |
| T6 | Editing an RFI questionnaire | $0.38 | $0.16 | $0.10 | **$0.64** | 27,680 | 18 |
| T7 | RFI workflow, versions and vendor visibility | $0.56 | $0.57 | $0.12 | **$1.25** | 37,410 | 24 |
| T8 | Vendor documents and vetting | $0.71 | $0.72 | $0.00 | **$1.44** | 49,582 | 21 |
| T8A | Vendor self-registration (Keycloak) | $1.63 | $0.84 | $1.01 | **$3.49** | 115,188 | 53 |
| T9 | Vendor responses | $0.64 | $0.16 | $0.03 | **$0.83** | 58,591 | 32 |
| T10 | Email notifications | $1.13 | $0.18 | $0.02 | **$1.34** | 59,068 | 47 |
| T11 | Frontend scaffold, OIDC login, role guard | $0.61 | $0.18 | $0.17 | **$0.96** | 45,363 | 31 |
| T12 | RFI list and builder (SurveyJS Creator) | $1.02 | $0.27 | $0.25 | **$1.55** | 79,894 | 74 |
| T13 | Responses and audit timeline views | $0.47 | $0.16 | $0.00 | **$0.64** | 20,130 | 26 |
| T14 | Vendor portal | $1.50 | $1.12 | $0.23 | **$2.86** | 90,181 | 60 |
| T15 | Vetting queue, question bank page, admin users | $1.51 | $0.81 | $0.49 | **$2.81** | 92,218 | 50 |
| T16 | End-to-end browser test (Playwright) against the deployed stack, and d | $4.34 | $0.00 | $0.00 | **$4.34** | 76,919 | 132 |
| T17 | Deadlines, auto-close and reminders | $1.19 | $0.96 | $0.16 | **$2.32** | 67,987 | 57 |
| T18 | Attachments and virus scanning | $3.80 | $1.27 | $0.28 | **$5.36** | 159,244 | 114 |
| T19 | Response drafts, submit, withdraw | $1.63 | $1.14 | $0.00 | **$2.78** | 79,331 | 64 |
| T20 | RFI addenda | $1.68 | $1.12 | $0.00 | **$2.80** | 93,697 | 48 |
| T21 | Vendor clarification Q&A | $6.01 | $0.27 | $3.19 | **$9.47** | 99,287 | 86 |
| T22 | Vendor qualification expiry | $8.34 | $1.16 | $0.00 | **$9.50** | 78,895 | 77 |
| T23 | Security hardening and retention | $2.88 | $1.58 | $0.96 | **$5.42** | 139,155 | 109 |
| T24 | Response export (CSV/Excel) | $1.04 | $0.91 | $0.18 | **$2.13** | 66,678 | 55 |
| T25 | Deploy: Dockerfiles, compose app profile, Docker Desktop run | $1.68 | $0.65 | $0.17 | **$2.50** | 52,950 | 72 |
| T26 | FirstRFP branding, blue theme and light/dark mode (user request) | $1.77 | $0.32 | $0.03 | **$2.12** | 99,199 | 83 |
| T27 | Keycloak login theme (user request) | $1.18 | $0.23 | $0.00 | **$1.41** | 47,642 | 57 |
| T28 | Architecture diagrams and documentation (user request) | $2.65 | $1.42 | $0.00 | **$4.07** | 99,912 | 112 |
| T29 | Scrub dev credentials and personal email from repo and history (user r | $1.09 | $0.00 | $0.00 | **$1.09** | 38,503 | 39 |
| T30 | Beginner install playbook and third-party licensing notes (user reques | $1.47 | $0.00 | $0.00 | **$1.47** | 45,621 | 55 |
| T31 | Keycloak data in Postgres, public landing page and register link (user | $1.95 | $1.33 | $0.17 | **$3.45** | 80,499 | 105 |
| T32 | Warm orange accent for the light theme (user request) | $1.05 | $0.00 | $0.00 | **$1.05** | 34,578 | 35 |
| Misc |  | $0.00 | $0.00 | $0.00 | **$0.08** | 2,334 | 2 |
| | **Subagent total** | | | | **$80.98** | | |

Most expensive tasks: T22 ($9.50); T21 ($9.47); T23 ($5.42); T18 ($5.36); T16 ($4.34). Cost tracks the size of the code touched and the number of fix rounds, not the calendar time.

## 5. Pricing basis and method

Prices are USD per million tokens, read from Anthropic's official pricing page (platform.claude.com/docs/en/about-claude/pricing) on 2026-11-26.

| Model | Input | 5-min cache write | 1-hour cache write | Cache read | Output |
|---|---:|---:|---:|---:|---:|
| Claude Sonnet 5.5 | $2 | $2.50 | $4 | $0.10 | $10 |
| Claude Opus 5.5 | $4 | $5 | $8 | $0.20 | $20 |
| Claude Haiku 5.5, prompt up to 100k tokens | $0.10 | $0.125 | $0.20 | $0.01 | $0.50 |
| Claude Haiku 5.5, prompt over 100k tokens | $0.50 | $0.625 | $1 | $0.05 | $2.50 |

Method:
- Usage was read from each session's own transcript: one record per model response, deduplicated because streamed responses are logged more than once.
- Each response was priced by its model, split into input, 5-minute and 1-hour cache writes, cache reads and output. Haiku responses used the higher tier when the prompt exceeded 100,000 tokens.
- All recorded calls used standard speed, global routing and the standard service tier, so no fast-mode or data-residency multipliers apply. The Batch API discount was not used.
- Task and role were assigned from each agent's opening instruction. Every one of the 86 agents was matched.

Model mix of the subagents: Sonnet 5.5 about 83% of output tokens (implementers and most reviews), Opus 5.5 about 12% (the security-sensitive reviews), Haiku 5.5 about 5% (quick fix re-reviews). The coordinating session ran on Sonnet 5.5.

## 6. What the review spend bought

Every task had an independent review in a fresh context. Defects caught and fixed before release (from the build ledger):

- Vendor status defaulted wrongly; audit ordering was unreliable (fixed with a sequence column).
- A question-promotion path leaked data across RFIs.
- Submit was possible from a state that should forbid it.
- A role was never assigned on registration, and a percent-encoded path bypassed the rate limit.
- Trailing JSON tokens and NUL characters were accepted (NUL caused server errors until fixed globally).
- Survey `completedHtml` placeholders could inject vendor answers as HTML.
- An admin could lock themselves out; reminders could be lost.
- Duplicate upload handlers; an export sanitiser gap.
- **A multi-factor-authentication bypass through the `admin-cli` client**, found in review and closed.
- A spoofable forwarded-for header and a LAN exposure in the proxy setup.

Counts: 33 tasks, 19 needed at least one fix round, 22 fix rounds in total. These are defects a one-pass build would have shipped.

## 7. Comparison with a human team (you supply the rate)

I have no data on your organisation's labour cost, so no comparison figure is asserted. Use this table with your own numbers. It assumes the same scope would take a human team N engineer-weeks; the build itself ran 17.6 working hours of wall-clock time.

| Assumed engineer-weeks | Fully loaded cost at $100/h | At $150/h | At $200/h | AI cost as % of the $150/h case |
|---:|---:|---:|---:|---:|
| 6 | $24,000 | $36,000 | $48,000 | 0.3% |
| 8 | $32,000 | $48,000 | $64,000 | 0.3% |
| 12 | $48,000 | $72,000 | $96,000 | 0.2% |
| 16 | $64,000 | $96,000 | $128,000 | 0.1% |

The weeks are placeholders for you to replace with your own estimate. The AI figure excludes the human time you spent directing the work, reviewing results and approving decisions, which was real and should be counted on the AI side of any fair comparison.

## 8. Caveats a reader should know

- **List price, not necessarily your bill.** Figures are what the same tokens would cost on the pay-as-you-go API. If the work ran under a subscription plan, the amount actually paid differs; these figures show the value consumed, and you hit plan session limits twice during the build.
- **Coordinating session is exact for this session only.** An older session file dated 22 November exists in the same project folder; it predates the brainstorming (25 November) and is not counted. Session context was compacted a number of times; the totals use the full recorded transcript, so compaction does not undercount.
- **Not included:** your time, hosting and electricity for the local Docker stack, any SurveyJS Creator licence (needed to remove trial mode), and the cost of rework that would follow production use.
- **Prices change.** Recomputing with a later price list needs the same usage data, which is preserved in the session transcripts.
- **Task attribution** is by each agent's opening instruction. Fix rounds resume the same agent, so a fix round's cost sits under its task's implementer line.
- **Quality claims** (defects caught, tests) come from the repo's ledger and test runs, not from this cost data.

## 9. Reproducing these numbers

Usage records live in the session transcripts under `~/.claude/projects/-Users-vikramgupta-Workspace-rfi-portal/` (coordinating session) and the session's `tasks/` directory (one file per subagent). Time data is in `docs/superpowers/reports/build-time-report.md`; per-task commits are in `docs/superpowers/reports/task-metrics.json`.
