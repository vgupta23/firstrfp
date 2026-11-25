package com.rfiportal.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.rfiportal.AbstractIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AuditServiceTest extends AbstractIntegrationTest {

    @Autowired AuditService audit;

    @Test
    void record_thenHistory_returnsEntriesInOrder() {
        UUID entityId = UUID.randomUUID();
        UUID actor1 = UUID.randomUUID();
        UUID actor2 = UUID.randomUUID();

        audit.record("RFI", entityId, "CREATED", actor1, Map.of("title", "First"));
        audit.record("RFI", entityId, "SUBMITTED", actor2, null);
        audit.record("RFI", UUID.randomUUID(), "CREATED", actor1, null);

        List<AuditLog> history = audit.history("RFI", entityId);

        assertThat(history).hasSize(2);
        assertThat(history).extracting(AuditLog::getAction).containsExactly("CREATED", "SUBMITTED");
        assertThat(history).extracting(AuditLog::getActorId).containsExactly(actor1, actor2);
        assertThat(history.get(0).getDetail()).containsEntry("title", "First");
        assertThat(history.get(1).getDetail()).isNull();
    }
}
