package com.rfiportal.vendor;

import java.util.UUID;

/** Answers whether the user is an actively QUALIFIED vendor (status QUALIFIED and not past qualifiedUntil). */
public interface VendorQualification {

    /**
     * The one SQL fragment for "actively qualified" over a vendors row aliased as {@code alias}; it has ONE positional
     * parameter, the current instant (taken from the Clock, never the DB). Java twin: Vendor#isActivelyQualified.
     */
    static String activeSql(String alias) {
        return "(" + alias + ".status = 'QUALIFIED' and (" + alias + ".qualified_until is null or " + alias
                + ".qualified_until > ?))";
    }

    boolean isQualified(UUID userId);
}
