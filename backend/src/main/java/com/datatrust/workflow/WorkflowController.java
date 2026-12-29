package com.datatrust.workflow;

import com.datatrust.security.CurrentUserProvider;
import com.datatrust.workflow.ApprovalDtos.Approval;
import com.datatrust.workflow.ApprovalDtos.ApprovalDetail;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/approvals")
@Tag(name = "Workflow")
public class WorkflowController {

    private final ApprovalService approvals;
    private final CurrentUserProvider users;

    public WorkflowController(ApprovalService approvals, CurrentUserProvider users) {
        this.approvals = approvals;
        this.users = users;
    }

    @GetMapping
    public List<Approval> list(@RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean mine) {
        return approvals.list(users.current(), status, mine);
    }

    @GetMapping("/{id}")
    public ApprovalDetail get(@PathVariable String id) {
        return approvals.get(users.current(), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Approval create(@Valid @RequestBody ApprovalDtos.CreateApproval req) {
        return approvals.create(users.current(), req);
    }

    @PostMapping("/{id}/decision")
    public Approval decide(@PathVariable String id, @Valid @RequestBody ApprovalDtos.Decision decision) {
        return approvals.decide(users.current(), id, decision);
    }

    @PostMapping("/{id}/resubmit")
    public Approval resubmit(@PathVariable String id, @RequestBody(required = false) ApprovalDtos.Resubmit body) {
        return approvals.resubmit(users.current(), id, body);
    }
}
