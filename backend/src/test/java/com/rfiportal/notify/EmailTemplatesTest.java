package com.rfiportal.notify;

import static org.assertj.core.api.Assertions.assertThat;

import com.rfiportal.notify.EmailTemplates.Email;
import com.rfiportal.notify.EmailTemplates.RfiRef;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EmailTemplatesTest {

    private static final String BASE = "https://portal.example.com";
    private final UUID id = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private RfiRef rfi(String title, String comment) {
        return new RfiRef(id, "RFI-2026-0007", title, comment);
    }

    @Test
    void everySubject_isPrefixed_andCarriesNumber() {
        for (Email e : new Email[] {
                EmailTemplates.submitted(rfi("T", null), BASE), EmailTemplates.approved(rfi("T", null), BASE),
                EmailTemplates.returned(rfi("T", "c"), BASE), EmailTemplates.published(rfi("T", null), BASE),
                EmailTemplates.closed(rfi("T", null), BASE), EmailTemplates.responseReceived(rfi("T", null), BASE),
                EmailTemplates.responseConfirmation(rfi("T", null), java.time.Instant.parse("2026-11-25T10:15:30Z"), BASE)}) {
            assertThat(e.subject()).startsWith("[RFI Portal] ").contains("RFI-2026-0007");
            assertThat(e.body()).contains("RFI-2026-0007").contains("T");
        }
    }

    @Test
    void staffLinks_pointToStaffPage_vendorLinks_toVendorPage() {
        assertThat(EmailTemplates.submitted(rfi("T", null), BASE).body()).contains(BASE + "/rfis/" + id);
        assertThat(EmailTemplates.approved(rfi("T", null), BASE).body()).contains(BASE + "/rfis/" + id);
        assertThat(EmailTemplates.responseReceived(rfi("T", null), BASE).body()).contains(BASE + "/rfis/" + id);
        assertThat(EmailTemplates.published(rfi("T", null), BASE).body()).contains(BASE + "/vendor/rfis/" + id);
        assertThat(EmailTemplates.closed(rfi("T", null), BASE).body()).contains(BASE + "/vendor/rfis/" + id);
    }

    @Test
    void responseConfirmation_hasSubjectTimestampAndResponseLink() {
        Email e = EmailTemplates.responseConfirmation(rfi("T", null), java.time.Instant.parse("2026-11-25T10:15:30Z"), BASE);
        assertThat(e.subject()).isEqualTo("[RFI Portal] Response received for RFI-2026-0007");
        assertThat(e.body()).contains("RFI-2026-0007").contains("2026-11-25T10:15:30Z")
                .contains(BASE + "/vendor/responses/" + id);
    }

    @Test
    void trailingSlashInBaseUrl_isTolerated() {
        assertThat(EmailTemplates.submitted(rfi("T", null), BASE + "/").body())
                .contains(BASE + "/rfis/" + id).doesNotContain("//rfis");
    }

    @Test
    void returned_includesComment() {
        Email e = EmailTemplates.returned(rfi("T", "Please add the budget section"), BASE);
        assertThat(e.body()).contains("Please add the budget section");
    }

    @Test
    void subject_stripsCrLf_fromTitle() {
        Email e = EmailTemplates.submitted(rfi("Evil\r\nBcc: attacker@example.com\nX", null), BASE);
        assertThat(e.subject()).doesNotContain("\r").doesNotContain("\n").contains("Evil Bcc: attacker@example.com X");
    }

    @Test
    void vendorDecision_linksToVendorHome_andIncludesNoteWhenPresent() {
        Email q = EmailTemplates.vendorQualified("Acme GmbH", "Welcome aboard", BASE);
        assertThat(q.subject()).startsWith("[RFI Portal] ");
        assertThat(q.body()).contains("Acme GmbH").contains("Welcome aboard").contains(BASE + "/vendor");
        Email r = EmailTemplates.vendorRejected("Acme GmbH", "Missing licence", BASE);
        assertThat(r.body()).contains("Missing licence").contains(BASE + "/vendor");
        assertThat(EmailTemplates.vendorRejected("Acme GmbH", null, BASE).body()).doesNotContain("Note:");
        assertThat(EmailTemplates.vendorQualified("Acme GmbH", "  ", BASE).body()).doesNotContain("Note:");
    }

    @Test
    void subject_stripsCrLf_fromNumber() {
        Email e = EmailTemplates.submitted(new RfiRef(id, "RFI-1\r\nBcc: x@example.com", "T", null), BASE);
        assertThat(e.subject()).doesNotContain("\r").doesNotContain("\n");
    }

    @Test
    void deadlineReminder_showsUtcDeadline_link_andDaysWording() {
        java.time.Instant close = java.time.Instant.parse("2026-12-01T09:30:00Z");
        Email three = EmailTemplates.deadlineReminder(rfi("T", null), close, 3, BASE);
        assertThat(three.subject()).isEqualTo("[RFI Portal] Reminder: RFI-2026-0007 closes in 3 days");
        assertThat(three.body()).contains("2026-12-01T09:30:00Z").contains("UTC").contains(BASE + "/vendor/rfis/" + id);
        Email one = EmailTemplates.deadlineReminder(rfi("T", null), close, 1, BASE);
        assertThat(one.subject()).isEqualTo("[RFI Portal] Reminder: RFI-2026-0007 closes in 1 day");
    }

    // ---- addenda

    private EmailTemplates.AddendumRef addendum(String title, String body, java.time.Instant newCloseAt) {
        return new EmailTemplates.AddendumRef(2, title, body, newCloseAt, null);
    }

    @Test
    void addendumPublished_subjectBodyDeadlineAndVendorLink() {
        Email e = EmailTemplates.addendumPublished(rfi("Cloud RFI", null),
                addendum("Clarification", "Line 1\nLine 2", java.time.Instant.parse("2026-12-15T10:00:00Z")), BASE);
        assertThat(e.subject()).isEqualTo("[RFI Portal] Addendum 2 for RFI-2026-0007");
        assertThat(e.body()).contains("RFI-2026-0007").contains("Cloud RFI").contains("Addendum 2").contains("Clarification")
                .contains("Line 1\nLine 2").contains("2026-12-15T10:00:00Z").contains("UTC")
                .contains(BASE + "/vendor/rfis/" + id);
        assertThat(EmailTemplates.addendumPublished(rfi("T", null), addendum("A", "B", null), BASE).body())
                .doesNotContain("New response deadline");
    }

    @Test
    void addendumPublished_truncatesLongBody_at2000Chars() {
        Email e = EmailTemplates.addendumPublished(rfi("T", null), addendum("A", "x".repeat(5000), null), BASE);
        assertThat(e.body()).contains("x".repeat(2000) + "\u2026read the full addendum in the portal")
                .doesNotContain("x".repeat(2001));
        Email exact = EmailTemplates.addendumPublished(rfi("T", null), addendum("A", "y".repeat(2000), null), BASE);
        assertThat(exact.body()).contains("y".repeat(2000)).doesNotContain("read the full addendum");
    }

    @Test
    void addendumPublished_truncationNeverSplitsASurrogatePair() {
        String body = "x".repeat(1999) + "\uD83D\uDE00" + "tail";
        String text = EmailTemplates.addendumPublished(rfi("T", null), addendum("A", body, null), BASE).body();
        assertThat(text).doesNotContain("\uD83D").contains("x".repeat(1999) + "\u2026read the full addendum");
    }

    @Test
    void addendumSubjects_areHeaderSafe() {
        Email e = EmailTemplates.addendumPublished(new RfiRef(id, "RFI-1\r\nBcc: x@example.com", "T", null),
                addendum("Evil\r\nBcc: y@example.com", "B", null), BASE);
        assertThat(e.subject()).doesNotContain("\r").doesNotContain("\n");
        for (Email s : new Email[] {
                EmailTemplates.addendumSubmitted(new RfiRef(id, "RFI-1\r\nBcc: x@example.com", "T", null), addendum("E\r\nX", "B", null), BASE),
                EmailTemplates.addendumApproved(rfi("E\r\nBcc: z", null), addendum("E\r\nX", "B", null), BASE),
                EmailTemplates.addendumReturned(rfi("E\r\nBcc: z", null), new EmailTemplates.AddendumRef(1, "E\r\nX", "B", null, "c"), BASE)}) {
            assertThat(s.subject()).doesNotContain("\r").doesNotContain("\n").startsWith("[RFI Portal] Addendum ");
        }
    }

    @Test
    void addendumStaffMails_linkToStaffPage_andReturnedCarriesComment() {
        assertThat(EmailTemplates.addendumSubmitted(rfi("T", null), addendum("A", "B", null), BASE).body())
                .contains(BASE + "/rfis/" + id);
        assertThat(EmailTemplates.addendumApproved(rfi("T", null), addendum("A", "B", null), BASE).body())
                .contains(BASE + "/rfis/" + id);
        Email r = EmailTemplates.addendumReturned(rfi("T", null),
                new EmailTemplates.AddendumRef(2, "A", "B", null, "Fix section 2"), BASE);
        assertThat(r.body()).contains("Fix section 2").contains(BASE + "/rfis/" + id);
    }

    @Test
    void clarificationAsked_truncatesQuestion_staffLink_headerSafeSubject() {
        Email e = EmailTemplates.clarificationAsked(rfi("T\r\nBcc: x@evil.test", null), "q".repeat(1500) + "\r\nBcc: y", BASE);
        assertThat(e.subject()).startsWith("[RFI Portal] New clarification question for RFI-2026-0007")
                .doesNotContain("\r").doesNotContain("\n");
        assertThat(e.body()).contains(BASE + "/rfis/" + id).contains("q".repeat(1000)).doesNotContain("q".repeat(1001));
    }

    @Test
    void clarificationPublished_truncatesBoth_surrogateSafe_vendorLink_noAsker() {
        String emoji = "\uD83D\uDE00";
        String q = "a".repeat(1999) + emoji + "tail";
        Email e = EmailTemplates.clarificationPublished(rfi("T", null), q, "b".repeat(2500), BASE);
        assertThat(e.subject()).isEqualTo("[RFI Portal] Clarification published for RFI-2026-0007");
        assertThat(e.body()).contains(BASE + "/vendor/rfis/" + id).contains("a".repeat(1999))
                .doesNotContain("tail").doesNotContain("b".repeat(2001)).contains("b".repeat(2000));
        assertThat(e.body().chars().filter(ch -> Character.isHighSurrogate((char) ch)).count())
                .isEqualTo(e.body().chars().filter(ch -> Character.isLowSurrogate((char) ch)).count());
    }
}
