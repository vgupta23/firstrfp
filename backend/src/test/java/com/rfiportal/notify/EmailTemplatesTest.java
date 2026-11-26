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
}
