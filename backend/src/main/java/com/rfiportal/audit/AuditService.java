package com.rfiportal.audit;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {

    private final AuditLogRepository repository;

    public AuditService(AuditLogRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void record(String entityType, UUID entityId, String action, UUID actorId, Map<String, Object> detail) {
        repository.save(new AuditLog(entityType, entityId == null ? null : entityId.toString(), action, actorId, detail));
    }

    @Transactional(readOnly = true)
    public List<AuditLog> history(String entityType, UUID entityId) {
        return repository.findByEntityTypeAndEntityIdOrderBySeqAsc(entityType, entityId.toString());
    }
}
