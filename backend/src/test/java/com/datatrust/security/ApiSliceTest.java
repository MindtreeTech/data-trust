package com.datatrust.security;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.SearchService;
import com.datatrust.catalogue.web.CatalogueController;
import com.datatrust.common.ApiException;
import com.datatrust.common.ProblemHandler;
import com.datatrust.common.TimeConfig;
import com.datatrust.common.person.PersonService;
import com.datatrust.issues.IssueController;
import com.datatrust.issues.IssueService;
import com.datatrust.quality.CheckRunIngestionService;
import com.datatrust.quality.QualityQueryService;
import com.datatrust.quality.RuleSyncService;
import com.datatrust.quality.web.QualityController;
import com.datatrust.workflow.ApprovalService;
import com.datatrust.workflow.WorkflowController;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Controller slice with the real security configuration (dev mode) and mocked services. */
@WebMvcTest(controllers = {MeController.class, DevAuthController.class, CatalogueController.class,
        QualityController.class, IssueController.class, WorkflowController.class})
@Import({SecurityConfig.class, ProblemHandler.class, CurrentUserProvider.class, TimeConfig.class})
class ApiSliceTest {

    @Autowired MockMvc mvc;

    @MockitoBean PersonService people;
    @MockitoBean CatalogueService catalogue;
    @MockitoBean SearchService search;
    @MockitoBean QualityQueryService quality;
    @MockitoBean RuleSyncService ruleSync;
    @MockitoBean CheckRunIngestionService ingestion;
    @MockitoBean IssueService issues;
    @MockitoBean ApprovalService approvals;

    static JwtRequestPostProcessor persona(String id, List<String> roles, List<String> domains) {
        return jwt().jwt(j -> j.subject(id).claim("name", id).claim("roles", roles).claim("domains", domains))
                .authorities(roles.stream().map(r -> (org.springframework.security.core.GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    static JwtRequestPostProcessor owner() {
        return persona("p-owner", List.of("DataOwner", "DataConsumer"), List.of("FIN"));
    }

    static JwtRequestPostProcessor consumer() {
        return persona("p-consumer", List.of("DataConsumer"), List.of("*"));
    }

    static JwtRequestPostProcessor pipeline() {
        return persona("p-pipeline", List.of("Pipeline"), List.of("*"));
    }

    @Test
    void unauthenticatedRequestsGetProblem401() throws Exception {
        mvc.perform(get("/api/v1/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void meReturnsClaims() throws Exception {
        mvc.perform(get("/api/v1/me").with(owner()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("p-owner"))
                .andExpect(jsonPath("$.roles", hasItem("DataOwner")))
                .andExpect(jsonPath("$.domains[0]").value("FIN"));
    }

    @Test
    void devPersonasAndTokenArePublicInDevMode() throws Exception {
        mvc.perform(get("/api/v1/auth/dev-personas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].persona").value("consumer"))
                .andExpect(jsonPath("$[?(@.persona=='steward')].roles[*]", hasItem("DataSteward")));
        mvc.perform(post("/api/v1/auth/dev-token").contentType(MediaType.APPLICATION_JSON).content("{\"persona\":\"steward\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.expiresAt").isString());
        mvc.perform(post("/api/v1/auth/dev-token").contentType(MediaType.APPLICATION_JSON).content("{\"persona\":\"nobody\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void issuedDevTokenIsAcceptedByTheResourceServer() throws Exception {
        String body = mvc.perform(post("/api/v1/auth/dev-token").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"persona\":\"owner\"}"))
                .andReturn().getResponse().getContentAsString();
        String token = body.replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("p-owner"))
                .andExpect(jsonPath("$.domains[0]").value("FIN"));
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token + "x"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void checkRunsRequirePipelineRole() throws Exception {
        String batch = "{\"runId\":\"r1\",\"results\":[{\"ruleKey\":\"k\",\"ruleVersion\":null,\"dataset\":\"gold.x\","
                + "\"finishedAt\":\"2026-12-28T01:00:00Z\",\"status\":\"PASSED\",\"observedValue\":\"0\"}]}";
        mvc.perform(post("/api/v1/check-runs").with(consumer()).contentType(MediaType.APPLICATION_JSON).content(batch))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        when(ingestion.ingest(any(), eq("p-pipeline"))).thenReturn(
                new CheckRunIngestionService.IngestResult(1, List.of("gold.x"), List.of("DQ-1043"), List.of()));
        mvc.perform(post("/api/v1/check-runs").with(pipeline()).contentType(MediaType.APPLICATION_JSON).content(batch))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(1))
                .andExpect(jsonPath("$.blockPublication[0]").value("gold.x"))
                .andExpect(jsonPath("$.issuesCreated[0]").value("DQ-1043"));
    }

    @Test
    void checkRunValidation() throws Exception {
        mvc.perform(post("/api/v1/check-runs").with(pipeline()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"results\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void ruleSyncAllowsPipelineAndAdminOnly() throws Exception {
        String body = "{\"gitCommit\":\"abc\",\"rules\":[]}";
        mvc.perform(post("/api/v1/rules/sync").with(owner()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        when(ruleSync.sync(any(), anyString())).thenReturn(new RuleSyncService.SyncResult(0, 0, 0, 0, List.of()));
        mvc.perform(post("/api/v1/rules/sync").with(persona("p-admin", List.of("Admin"), List.of("*")))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(0));
    }

    @Test
    void selfApprovalIsForbiddenWithContractMessage() throws Exception {
        when(approvals.decide(any(), eq("AR-1003"), any()))
                .thenThrow(ApiException.forbidden(ApprovalService.SELF_APPROVAL));
        mvc.perform(post("/api/v1/approvals/AR-1003/decision").with(owner()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.detail").value("The requester cannot approve their own change."));
    }

    @Test
    void unmetCertificationChecksAre422WithErrors() throws Exception {
        when(approvals.decide(any(), eq("AR-1002"), any())).thenThrow(new ApiException(
                HttpStatus.UNPROCESSABLE_CONTENT, "Unprocessable request", "Certification checks not met",
                List.of("30-day score is 86, needs at least 90")));
        mvc.perform(post("/api/v1/approvals/AR-1002/decision").with(owner()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("Certification checks not met"))
                .andExpect(jsonPath("$.errors[0]").value("30-day score is 86, needs at least 90"));
    }

    @Test
    void invalidTransitionIs409() throws Exception {
        when(approvals.decide(any(), eq("AR-1005"), any())).thenThrow(ApiException.conflict("A APPROVED request cannot be rejected."));
        mvc.perform(post("/api/v1/approvals/AR-1005/decision").with(owner()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REJECT\",\"reason\":\"no\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void resolvingCriticalWithoutRootCauseIs422() throws Exception {
        when(issues.update(any(), eq("DQ-1042"), any()))
                .thenThrow(ApiException.unprocessable("A root cause is required to resolve a critical issue."));
        mvc.perform(patch("/api/v1/issues/DQ-1042").with(owner()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail", containsString("root cause")));
    }

    @Test
    void issueListPassesFiltersAndCaller() throws Exception {
        when(issues.list(any(), any())).thenAnswer(inv -> {
            CurrentUser u = inv.getArgument(0);
            var q = (com.datatrust.issues.IssueDtos.IssueQuery) inv.getArgument(1);
            return new com.datatrust.common.PageResult<>(List.of(Map.of("caller", u.id(), "mine", q.mine(),
                    "pastSla", q.pastSla(), "size", q.size())), 1, q.page(), q.size());
        });
        mvc.perform(get("/api/v1/issues?mine=true&pastSla=true&size=500").with(owner()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.size").value(200))
                .andExpect(jsonPath("$.items[0].caller").value("p-owner"))
                .andExpect(jsonPath("$.items[0].mine").value(true));
    }

    @Test
    void notFoundIsProblem404() throws Exception {
        when(catalogue.detail(any(), eq("gold.nope"))).thenThrow(ApiException.notFound("Dataset gold.nope"));
        mvc.perform(get("/api/v1/datasets/gold.nope").with(consumer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Not found"));
    }

    @Test
    void corsAllowsThePortalOrigin() throws Exception {
        mvc.perform(options("/api/v1/me").header("Origin", "http://localhost:4200")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:4200"));
        mvc.perform(options("/api/v1/me").header("Origin", "http://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden());
    }
}
