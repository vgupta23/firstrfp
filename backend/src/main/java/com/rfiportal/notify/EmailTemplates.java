package com.rfiportal.notify;

import java.util.UUID;

/** Plain-text email templates as pure functions: adding a notification means adding one method here. */
public final class EmailTemplates {

    private static final String PREFIX = "[RFI Portal] ";
    private static final int MAX_SUBJECT_VALUE = 120;

    private EmailTemplates() {}

    /** A rendered message; the subject is already free of CR/LF. */
    public record Email(String subject, String body) {}

    /** The RFI facts a template needs; returnComment is only used by the returned template. */
    public record RfiRef(UUID id, String number, String title, String returnComment) {}

    /** The addendum facts a template needs; returnComment is only used by the returned template. */
    public record AddendumRef(int number, String title, String body, java.time.Instant newCloseAt, String returnComment) {}

    // ---- staff-facing

    public static Email submitted(RfiRef rfi, String baseUrl) {
        return rfiMail(rfi, "submitted for approval", "Please review and approve or return it.", staffLink(rfi, baseUrl), null);
    }

    public static Email approved(RfiRef rfi, String baseUrl) {
        return rfiMail(rfi, "approved", "It can now be published to qualified vendors.", staffLink(rfi, baseUrl), null);
    }

    public static Email returned(RfiRef rfi, String baseUrl) {
        String comment = blankToNull(rfi.returnComment());
        return rfiMail(rfi, "returned for changes", "Please revise it and submit it again.", staffLink(rfi, baseUrl),
                comment == null ? null : "Comment from Legal: " + comment);
    }

    public static Email responseReceived(RfiRef rfi, String baseUrl) {
        return rfiMail(rfi, "received a new vendor response", "You can review it on the RFI page.", staffLink(rfi, baseUrl), null);
    }

    public static Email addendumSubmitted(RfiRef rfi, AddendumRef a, String baseUrl) {
        return addendumStaffMail(rfi, a, "submitted for approval", "Please review and approve or return it.", null, baseUrl);
    }

    public static Email addendumApproved(RfiRef rfi, AddendumRef a, String baseUrl) {
        return addendumStaffMail(rfi, a, "approved and published to qualified vendors", "Vendors have been notified.", null,
                baseUrl);
    }

    public static Email addendumReturned(RfiRef rfi, AddendumRef a, String baseUrl) {
        String comment = blankToNull(a.returnComment());
        return addendumStaffMail(rfi, a, "returned for changes", "Please revise it and submit it again.",
                comment == null ? null : "Comment from Legal: " + comment, baseUrl);
    }

    // ---- vendor-facing

    private static final int MAX_ADDENDUM_BODY = 2000;

    /** Tells a qualified vendor about a published addendum: the text (truncated), any new UTC deadline and the link. */
    public static Email addendumPublished(RfiRef rfi, AddendumRef a, String baseUrl) {
        String subject = PREFIX + "Addendum " + a.number() + " for " + headerSafe(rfi.number());
        StringBuilder b = new StringBuilder();
        b.append("RFI ").append(rfi.number()).append(" - ").append(rfi.title()).append("\n\n");
        b.append("Addendum ").append(a.number()).append(": ").append(a.title()).append("\n\n");
        b.append(truncate(a.body())).append("\n\n");
        if (a.newCloseAt() != null) {
            b.append("New response deadline: ").append(a.newCloseAt()).append(" (UTC)\n\n");
        }
        b.append(vendorLink(rfi, baseUrl)).append("\n");
        return new Email(subject, b.toString());
    }

    /** Confirmation to the vendor on every submit; the timestamp is the exact UTC instant of the submission. */
    public static Email responseConfirmation(RfiRef rfi, java.time.Instant submittedAt, String baseUrl) {
        String subject = PREFIX + "Response received for " + headerSafe(rfi.number());
        StringBuilder b = new StringBuilder();
        b.append("RFI ").append(rfi.number()).append(" - ").append(rfi.title()).append("\n\n");
        b.append("We received your response.\n\n");
        b.append("Submitted: ").append(submittedAt).append(" (UTC)\n\n");
        b.append("You can review it, and revise or withdraw it until the RFI closes:\n")
                .append(base(baseUrl)).append("/vendor/responses/").append(rfi.id()).append("\n");
        return new Email(subject, b.toString());
    }

    /** Tells the RFI creator about a new vendor question (truncated); the asker is not named. */
    public static Email clarificationAsked(RfiRef rfi, String question, String baseUrl) {
        String subject = PREFIX + "New clarification question for " + headerSafe(rfi.number());
        StringBuilder b = new StringBuilder();
        b.append("RFI ").append(rfi.number()).append(" - ").append(rfi.title()).append("\n\n");
        b.append("A vendor asked a question:\n\n").append(truncate(question, 1000, "\u2026")).append("\n\n");
        b.append("Answer it on the RFI page:\n").append(staffLink(rfi, baseUrl)).append("\n");
        return new Email(subject, b.toString());
    }

    /** Tells qualified vendors about a published clarification: the PUBLIC question and the answer, never the asker. */
    public static Email clarificationPublished(RfiRef rfi, String publicQuestion, String answer, String baseUrl) {
        String subject = PREFIX + "Clarification published for " + headerSafe(rfi.number());
        StringBuilder b = new StringBuilder();
        b.append("RFI ").append(rfi.number()).append(" - ").append(rfi.title()).append("\n\n");
        b.append("Question:\n").append(truncate(publicQuestion, MAX_ADDENDUM_BODY, "\u2026read the full text in the portal"))
                .append("\n\n");
        b.append("Answer:\n").append(truncate(answer, MAX_ADDENDUM_BODY, "\u2026read the full text in the portal"))
                .append("\n\n");
        b.append(vendorLink(rfi, baseUrl)).append("\n");
        return new Email(subject, b.toString());
    }

    public static Email published(RfiRef rfi, String baseUrl) {
        return rfiMail(rfi, "published and open for responses", "You are invited to respond.", vendorLink(rfi, baseUrl), null);
    }

    public static Email closed(RfiRef rfi, String baseUrl) {
        return rfiMail(rfi, "closed; it no longer accepts responses", "Thank you for your response.", vendorLink(rfi, baseUrl), null);
    }

    /** Reminder that an RFI closes soon; the deadline is shown as the exact UTC instant. */
    public static Email deadlineReminder(RfiRef rfi, java.time.Instant closeAt, int days, String baseUrl) {
        String in = days == 1 ? "1 day" : days + " days";
        String subject = PREFIX + "Reminder: " + headerSafe(rfi.number()) + " closes in " + in;
        StringBuilder b = new StringBuilder();
        b.append("RFI ").append(rfi.number()).append(" - ").append(rfi.title()).append("\n\n");
        b.append("This RFI closes in ").append(in).append(" and we have not yet received your response.\n\n");
        b.append("Deadline: ").append(closeAt).append(" (UTC)\n\n");
        b.append("Please submit your response before then.\n\n").append(vendorLink(rfi, baseUrl)).append("\n");
        return new Email(subject, b.toString());
    }

    public static Email vendorQualified(String legalName, String note, String baseUrl) {
        return vendorMail(legalName, "qualified", "You can now respond to published RFIs.", note, baseUrl);
    }

    public static Email vendorRejected(String legalName, String note, String baseUrl) {
        return vendorMail(legalName, "rejected", "Your registration was not accepted.", note, baseUrl);
    }

    public record ExpiringVendor(String legalName, java.time.Instant qualifiedUntil) {}

    public static Email vendorExpired(String legalName, String note, String baseUrl) {
        StringBuilder b = new StringBuilder();
        b.append("Vendor: ").append(legalName).append("\n\n");
        b.append("Your qualification has expired.\n\n");
        b.append("To start re-vetting, upload new NDA and credit-check documents in the portal. Active RFIs is disabled ")
                .append("until Legal qualifies you again. Responses you already submitted remain visible to the RFI team.\n\n")
                .append(base(baseUrl)).append("/vendor\n");
        return new Email(PREFIX + "Your qualification has expired", b.toString());
    }

    public static Email qualificationExpiringVendor(String legalName, java.time.Instant until, String baseUrl) {
        String date = date(until);
        StringBuilder b = new StringBuilder();
        b.append("Vendor: ").append(legalName).append("\n\n");
        b.append("Your qualification expires on ").append(date).append(" (UTC).\n\n");
        b.append("After it expires, please prepare updated NDA and credit-check documents and upload them in the ")
                .append("portal so Legal can re-qualify you.\n\n").append(base(baseUrl)).append("/vendor\n");
        return new Email(PREFIX + "Your qualification expires on " + date, b.toString());
    }

    public static Email qualificationsExpiring(java.util.List<ExpiringVendor> vendors, String baseUrl) {
        StringBuilder b = new StringBuilder();
        b.append(vendors.size()).append(" vendor qualification(s) expire within 30 days:\n\n");
        for (ExpiringVendor v : vendors) {
            b.append("- ").append(v.legalName()).append(" - ").append(date(v.qualifiedUntil())).append("\n");
        }
        b.append("\n").append(base(baseUrl)).append("/vendors\n");
        return new Email(PREFIX + vendors.size() + " vendor qualification(s) expiring soon", b.toString());
    }

    private static String date(java.time.Instant i) {
        return i.atZone(java.time.ZoneOffset.UTC).toLocalDate().toString();
    }

    // ---- helpers

    /** Removes CR/LF and other control characters so a value can never inject mail headers. */
    static String headerSafe(String value) {
        if (value == null) {
            return "";
        }
        String flat = value.replaceAll("[\\p{Cntrl}\\u2028\\u2029]+", " ").strip();
        return flat.length() > MAX_SUBJECT_VALUE ? flat.substring(0, MAX_SUBJECT_VALUE) + "..." : flat;
    }

    private static Email rfiMail(RfiRef rfi, String action, String hint, String link, String extra) {
        String subject = PREFIX + headerSafe(rfi.number()) + " " + action + ": " + headerSafe(rfi.title());
        StringBuilder b = new StringBuilder();
        b.append("RFI ").append(rfi.number()).append(" - ").append(rfi.title()).append("\n\n");
        b.append("This RFI was ").append(action).append(".\n");
        if (extra != null) {
            b.append("\n").append(extra).append("\n");
        }
        b.append("\n").append(hint).append("\n\n").append(link).append("\n");
        return new Email(subject, b.toString());
    }

    private static Email vendorMail(String legalName, String outcome, String hint, String note, String baseUrl) {
        String subject = PREFIX + "Your vendor registration was " + headerSafe(outcome);
        StringBuilder b = new StringBuilder();
        b.append("Vendor registration: ").append(legalName).append("\n\n");
        b.append("Your registration was ").append(outcome).append(".\n");
        String n = blankToNull(note);
        if (n != null) {
            b.append("\nNote: ").append(n).append("\n");
        }
        b.append("\n").append(hint).append("\n\n").append(base(baseUrl)).append("/vendor\n");
        return new Email(subject, b.toString());
    }

    private static Email addendumStaffMail(RfiRef rfi, AddendumRef a, String action, String hint, String extra,
            String baseUrl) {
        String subject = PREFIX + "Addendum " + a.number() + " for " + headerSafe(rfi.number()) + " " + action;
        StringBuilder b = new StringBuilder();
        b.append("RFI ").append(rfi.number()).append(" - ").append(rfi.title()).append("\n\n");
        b.append("Addendum ").append(a.number()).append(" (").append(a.title()).append(") was ").append(action).append(".\n");
        if (extra != null) {
            b.append("\n").append(extra).append("\n");
        }
        b.append("\n").append(hint).append("\n\n").append(staffLink(rfi, baseUrl)).append("\n");
        return new Email(subject, b.toString());
    }

    private static String truncate(String body) {
        return truncate(body, MAX_ADDENDUM_BODY, "\u2026read the full addendum in the portal");
    }

    /** At most max characters, never cutting a surrogate pair in half. */
    private static String truncate(String body, int max, String suffix) {
        String text = body == null ? "" : body;
        if (text.length() <= max) {
            return text;
        }
        int end = max;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end) + suffix;
    }

    private static String staffLink(RfiRef rfi, String baseUrl) { return base(baseUrl) + "/rfis/" + rfi.id(); }

    private static String vendorLink(RfiRef rfi, String baseUrl) { return base(baseUrl) + "/vendor/rfis/" + rfi.id(); }

    private static String base(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
