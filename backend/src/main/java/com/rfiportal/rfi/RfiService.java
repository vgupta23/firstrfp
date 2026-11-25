package com.rfiportal.rfi;

import com.rfiportal.audit.AuditService;
import com.rfiportal.security.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RfiService {

    private final RfiRepository rfis;
    private final RfiNumberGenerator numbers;
    private final AuditService audit;
    private final Clock clock;

    public RfiService(RfiRepository rfis, RfiNumberGenerator numbers, AuditService audit, Clock clock) {
        this.rfis = rfis;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Rfi create(CurrentUser me, String title, String description, Instant closeAt) {
        Instant now = clock.instant();
        String number = numbers.next(now.atZone(ZoneOffset.UTC).getYear());
        Rfi rfi = rfis.save(new Rfi(number, title, description, me.userId(), now, closeAt));
        Map<String, Object> detail = new HashMap<>();
        detail.put("rfiNumber", number);
        detail.put("title", title);
        audit.record("RFI", rfi.getId(), "RFI_CREATED", me.userId(), detail);
        return rfi;
    }
}
