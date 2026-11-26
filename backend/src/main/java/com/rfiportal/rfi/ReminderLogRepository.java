package com.rfiportal.rfi;

import java.sql.Array;
import java.util.Collection;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Access to reminder_log, the once-only record of sent deadline reminders. */
@Repository
public class ReminderLogRepository {

    private final JdbcTemplate jdbc;

    public ReminderLogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Forgets reminders whose delivery could not even be scheduled so the next job run retries them. Own transaction:
     * it is called from an AFTER_COMMIT listener where the originating transaction is already finished.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int delete(UUID rfiId, String kind, Collection<UUID> vendorIds) {
        if (vendorIds.isEmpty()) {
            return 0;
        }
        return jdbc.execute((java.sql.Connection con) -> {
            Array ids = con.createArrayOf("uuid", vendorIds.toArray());
            try (var ps = con.prepareStatement(
                    "delete from reminder_log where rfi_id = ? and kind = ? and vendor_id = any (?)")) {
                ps.setObject(1, rfiId);
                ps.setString(2, kind);
                ps.setArray(3, ids);
                return ps.executeUpdate();
            } finally {
                ids.free();
            }
        });
    }
}
