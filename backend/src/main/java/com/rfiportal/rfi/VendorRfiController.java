package com.rfiportal.rfi;

import com.rfiportal.security.CurrentUser;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/vendor/rfis")
@PreAuthorize("hasRole('VENDOR_ROLE')")
public class VendorRfiController {

    private final RfiWorkflowService workflow;

    public VendorRfiController(RfiWorkflowService workflow) {
        this.workflow = workflow;
    }

    @GetMapping
    public List<VendorRfiResponse> list(CurrentUser me) {
        return workflow.vendorList(me);
    }

    @GetMapping("/{id}")
    public VendorRfiResponse get(CurrentUser me, @PathVariable UUID id) {
        return workflow.vendorGet(me, id);
    }
}
