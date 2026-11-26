# Domain events, jobs and emails

See [architecture.md](architecture.md) for how these fit into the system.

## How notifications work

1. A service publishes a domain event (`com.rfiportal.notify.DomainEvents`) **inside** its transaction.
2. `NotificationService` handles each event with `@TransactionalEventListener(phase = AFTER_COMMIT)`: a rolled-back
   change sends nothing.
3. The listener hands the work to a dedicated executor (`notify-` threads; `rfi.notify.pool-size` 2,
   `rfi.notify.queue-capacity` 200; inline when `rfi.notify.async=false`, used by tests). The request never waits for SMTP.
4. The worker loads the data, renders a plain-text template (`EmailTemplates`, subjects prefixed `[RFI Portal] `) and
   sends **one message per recipient** from `rfi.notify.from`. Recipients are trimmed and de-duplicated case-insensitively.

Links in the mails use `rfi.public-base-url`. Staff-facing mails link to the RFI page; vendor-facing mails to the vendor portal.

## Events and who is emailed

| Event | Raised when | Recipients | Subject pattern |
| --- | --- | --- | --- |
| `RfiSubmitted` | SME submits to Legal | all enabled Keycloak users with `legal_role` | `RFI-n submitted for approval: <title>` |
| `RfiApproved` | Legal approves | RFI creator | `RFI-n approved: <title>` |
| `RfiReturned` | Legal returns | RFI creator (includes Legal's comment) | `RFI-n returned for changes: <title>` |
| `RfiPublished` | SME publishes | all actively qualified vendors | `RFI-n published and open for responses: <title>` |
| `RfiClosed` | manual close or deadline job | vendors with a SUBMITTED response | `RFI-n closed; it no longer accepts responses: <title>` |
| `DeadlineReminders` | deadline job | one batch per (RFI, kind): qualified vendors without a SUBMITTED response whose reminder row was just inserted | `Reminder: RFI-n closes in 3 days` / `1 day` |
| `ResponseSubmitted` | vendor submits | vendor (confirmation with stored submission time, every submit); RFI creator only on the first submission (`RFI-n received a new vendor response: <title>`) | `Response received for RFI-n` |
| `AddendumSubmitted` | SME submits addendum | Legal | `Addendum k for RFI-n submitted for approval` |
| `AddendumReturned` | Legal returns addendum | RFI creator | `Addendum k for RFI-n returned for changes` |
| `AddendumPublished` | Legal approves addendum | all qualified vendors, plus the creator gets a "approved and published" note | `Addendum k for RFI-n` |
| `ClarificationAsked` | vendor asks | RFI creator | `New clarification question for RFI-n` |
| `ClarificationAnswered` | SME answers | all qualified vendors, only on a first publication (first answer or re-answer after unpublish); edits send nothing | `Clarification published for RFI-n` |
| `VendorQualified` | status becomes QUALIFIED (qualify or pre-vet; not for a renewal that stays QUALIFIED) | the vendor | `Your vendor registration was qualified` |
| `VendorRejected` | Legal rejects | the vendor (includes the decision note) | `Your vendor registration was rejected` |
| `VendorExpired` | expiry job or lazy expiry | the vendor | `Your qualification has expired` |
| `QualificationExpiring` | expiry job, once per qualification, within 30 days of `qualified_until` | the vendor | `Your qualification expires on <date>` |
| `QualificationsExpiring` | same job run | all enabled `legal_role` users: one batch email listing every vendor warned in the run | `N vendor qualification(s) expiring soon` |

"Qualified vendors" always means actively qualified at send time (status QUALIFIED and not past `qualified_until`).
Legal recipients are the users the `legal_role` is directly assigned to in Keycloak (not via groups or composites).

Emails sent by Keycloak itself (not by the backend): verify-email and set-password links for self-registered vendors
and admin-created internal users (link lifespan 24 h), delivered to Mailpit in dev. These are Keycloak's default,
unthemed templates.

## Scheduled jobs

| Job | Enabled property (default) | Interval property (default) | Lock key |
| --- | --- | --- | --- |
| `RfiDeadlineJob` | `rfi.deadline.enabled` (true) | `rfi.deadline.job-interval` (60s) | 7154002 |
| `QualificationExpiryJob` | `rfi.vendor.expiry-enabled` (true) | `rfi.vendor.expiry-job-interval` (6h) | 7154003 |
| `RetentionJob` | `rfi.retention.enabled` (true) | `rfi.retention.job-interval` (24h), `rfi.retention.initial-delay` (5m) | 7154004 |

Admin user mutations hold the blocking advisory lock 7154001 (`pg_advisory_xact_lock`) instead of a job lock.

All schedulers use `fixedDelay`, so runs never overlap within one instance; the Postgres advisory transaction lock
(`pg_try_advisory_xact_lock`) stops several instances from running the same job at once (the loser simply returns).

**RfiDeadlineJob**

1. Closes every PUBLISHED RFI with `close_at <= now` through the same CLOSE transition as a manual close, with a null
   actor (`"actor":"system"` in the audit detail) and re-checks under the row lock (an RFI extended in the meantime is skipped).
2. For PUBLISHED RFIs closing within 3 days, inserts `reminder_log` rows for actively qualified vendors that have no
   SUBMITTED response (DRAFT and WITHDRAWN count as "no response"). Kind `1D` when closing within a day, else `3D`; an RFI
   first seen inside the last day only ever gets `1D`. Each (RFI, vendor, kind) is sent once (primary key). Extending a
   deadline deletes the RFI's log rows so reminders can fire again. If the mail executor rejects the batch, the just
   inserted rows are deleted so the next run retries.

**QualificationExpiryJob**

1. QUALIFIED vendors with `qualified_until <= now` become EXPIRED (`VendorExpired`).
2. QUALIFIED vendors expiring within 30 days with no warning yet: set `expiry_warning_sent_at`, publish
   `QualificationExpiring` per vendor and one `QualificationsExpiring` batch. The batch event is published inside the outer
   transaction, so Legal's mail goes out after the run commits.

**RetentionJob**

1. Vendors REJECTED longer than `rfi.retention.rejected-vendor-documents-years` (2): their `vendor_documents` rows and
   RESPONSE attachments uploaded at or before the rejection (except files named in any submitted answer) are deleted, files
   removed after commit; audit `RETENTION_DOCUMENTS_PURGED`. The vendor row stays.
2. CLOSED RFIs older than `rfi.retention.closed-rfi-years` (7) get `purge_eligible = true` (and their responses); audit
   `RETENTION_FLAGGED`. Nothing is deleted automatically.
3. RESPONSE attachments older than `rfi.retention.orphan-attachment-days` (30) that no draft or submitted answer of the
   uploader's response mentions are deleted; audit `ATTACHMENT_SWEPT`.

## Failure isolation

- **Per item:** each RFI, vendor, document or attachment in a job runs in its own `REQUIRES_NEW` transaction; a failure
  is logged (id and exception class only) and the rest continue. A second run finds nothing left to do.
- **Mail:** nothing in `NotificationService` propagates. Failure to prepare a message is logged; a failure for one
  recipient (including an invalid address) is logged and the remaining recipients still get theirs; a full queue is logged
  (reminders additionally roll their log rows back). Business operations are never rolled back because of mail.
- **SMTP timeouts:** connect 5 s, read 10 s, write 10 s (`MAIL_SMTP_*_TIMEOUT_MS`), so a hung server cannot pin the workers.
- **Registration:** runs on its own executor (`rfi.registration.pool-size` 2, queue 50); a full queue is the only
  failure the caller sees (503). Other failures are compensated (the Keycloak user is deleted if the DB write fails) and logged.
- **Files:** stored files are deleted if their transaction rolls back and, for deletes, only after commit.
- **Keycloak down:** admin endpoints answer `502`; token validation fails with `401` until the signing keys can be fetched.
