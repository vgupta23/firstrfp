package com.rfiportal.vendor;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class JdbcVendorQualification implements VendorQualification {

    private final JdbcTemplate jdbc;

    public JdbcVendorQualification(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isQualified(UUID userId) {
        if (userId == null) {
            return false;
        }
        Integer n = jdbc.queryForObject(
                "select count(*) from vendors where user_id = ? and status = 'QUALIFIED'", Integer.class, userId);
        return n != null && n > 0;
    }
}
