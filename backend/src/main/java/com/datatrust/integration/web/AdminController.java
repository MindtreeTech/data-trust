package com.datatrust.integration.web;

import com.datatrust.catalogue.CatalogueJobs;
import com.datatrust.common.PageResult;
import com.datatrust.common.audit.AuditEntry;
import com.datatrust.common.audit.AuditService;
import com.datatrust.integration.IntegrationMessage;
import com.datatrust.integration.IntegrationMessageRepository;
import com.datatrust.integration.OutboxEvent;
import com.datatrust.integration.OutboxRepository;
import com.datatrust.security.CurrentUserProvider;
import com.datatrust.workflow.CertificationService;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Integration and admin (FR-8): message/event/audit logs and job triggers. */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAnyRole('Admin', 'DataSteward')")
@Tag(name = "Admin")
public class AdminController {

    private final IntegrationMessageRepository messages;
    private final OutboxRepository outbox;
    private final AuditService audit;
    private final CertificationService certification;
    private final CatalogueJobs catalogueJobs;
    private final CurrentUserProvider users;

    public AdminController(IntegrationMessageRepository messages, OutboxRepository outbox, AuditService audit,
            CertificationService certification, CatalogueJobs catalogueJobs, CurrentUserProvider users) {
        this.messages = messages;
        this.outbox = outbox;
        this.audit = audit;
        this.certification = certification;
        this.catalogueJobs = catalogueJobs;
        this.users = users;
    }

    @GetMapping("/integration-messages")
    public PageResult<IntegrationMessage> integrationMessages(@RequestParam(required = false) String channel,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return messages.page(channel, PageResult.safePage(page), PageResult.safeSize(size));
    }

    @GetMapping("/events")
    public PageResult<OutboxEvent> events(@RequestParam(required = false) String type,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return outbox.page(type, PageResult.safePage(page), PageResult.safeSize(size));
    }

    @GetMapping("/audit")
    public PageResult<AuditEntry> audit(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return audit.page(PageResult.safePage(page), PageResult.safeSize(size));
    }

    @PostMapping("/certification/expire")
    public Map<String, Integer> expireCertifications() {
        int n = certification.expire();
        audit.record(users.current().id(), "CERTIFICATION_EXPIRY_RUN", "job", null, Map.of("expired", n));
        return Map.of("expired", n);
    }

    @PostMapping("/search/reindex")
    public ResponseEntity<Map<String, String>> reindex() {
        String actor = users.current().id();
        CompletableFuture.runAsync(() -> catalogueJobs.reindexNow(actor));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("status", "accepted"));
    }

    @PostMapping("/catalog/sync")
    public ResponseEntity<Map<String, String>> catalogSync() {
        String actor = users.current().id();
        CompletableFuture.runAsync(() -> catalogueJobs.syncNow(actor));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("status", "accepted"));
    }
}
