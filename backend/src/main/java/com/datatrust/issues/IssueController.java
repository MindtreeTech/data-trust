package com.datatrust.issues;

import com.datatrust.common.PageResult;
import com.datatrust.issues.IssueDtos.CreateIssue;
import com.datatrust.issues.IssueDtos.Issue;
import com.datatrust.issues.IssueDtos.IssueDetail;
import com.datatrust.issues.IssueDtos.IssueQuery;
import com.datatrust.issues.IssueDtos.PatchIssue;
import com.datatrust.issues.IssueDtos.Summary;
import com.datatrust.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/issues")
@Tag(name = "Issues")
public class IssueController {

    private final IssueService issues;
    private final CurrentUserProvider users;

    public IssueController(IssueService issues, CurrentUserProvider users) {
        this.issues = issues;
        this.users = users;
    }

    @GetMapping
    public PageResult<Issue> list(@RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean mine, @RequestParam(defaultValue = "false") boolean pastSla,
            @RequestParam(required = false) String domain, @RequestParam(required = false) String severity,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return issues.list(users.current(), new IssueQuery(status, mine, pastSla, domain, severity,
                PageResult.safePage(page), PageResult.safeSize(size)));
    }

    @GetMapping("/summary")
    public Summary summary() {
        return issues.summary(users.current());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Issue create(@Valid @RequestBody CreateIssue req) {
        return issues.create(users.current(), req);
    }

    @GetMapping("/{id}")
    public IssueDetail get(@PathVariable String id) {
        return issues.get(users.current(), id);
    }

    @PatchMapping("/{id}")
    public Issue patch(@PathVariable String id, @RequestBody PatchIssue req) {
        return issues.update(users.current(), id, req);
    }
}
