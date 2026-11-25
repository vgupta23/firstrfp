package com.rfiportal.rfi;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Issues RFI numbers from a per-year counter using one atomic upsert statement. */
@Component
public class RfiNumberGenerator {

    private static final String NEXT_SQL =
            "INSERT INTO rfi_counter (year, last) VALUES (?, 1) "
                    + "ON CONFLICT (year) DO UPDATE SET last = rfi_counter.last + 1 RETURNING last";

    private final JdbcTemplate jdbc;

    public RfiNumberGenerator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String next(int year) {
        Integer seq = jdbc.queryForObject(NEXT_SQL, Integer.class, year);
        return "RFI-%d-%04d".formatted(year, seq);
    }
}
