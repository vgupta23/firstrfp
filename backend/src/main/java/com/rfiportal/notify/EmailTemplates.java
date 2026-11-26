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

    // ---- vendor-facing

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

    private static String staffLink(RfiRef rfi, String baseUrl) { return base(baseUrl) + "/rfis/" + rfi.id(); }

    private static String vendorLink(RfiRef rfi, String baseUrl) { return base(baseUrl) + "/vendor/rfis/" + rfi.id(); }

    private static String base(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
