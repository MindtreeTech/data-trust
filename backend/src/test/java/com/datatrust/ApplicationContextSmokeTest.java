package com.datatrust;

import static org.hamcrest.Matchers.hasKey;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Boots the whole application without a database (Flyway off, lazy pool, seed adjuster off) to prove the wiring,
 * security, OpenAPI and health probes. Endpoints that touch the database are covered by the Testcontainers ITs.
 */
@SpringBootTest(properties = {
    "spring.flyway.enabled=false",
    "dt.seed.adjust=false",
    "dt.db.url=jdbc:sqlserver://localhost:1;databaseName=none;loginTimeout=1",
    "management.health.db.enabled=false"
})
@AutoConfigureMockMvc
class ApplicationContextSmokeTest {

    @Autowired MockMvc mvc;

    @Test
    void openApiDocumentListsTheContractEndpoints() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths", hasKey("/api/v1/search")))
                .andExpect(jsonPath("$.paths", hasKey("/api/v1/domains/{code}/scorecard")))
                .andExpect(jsonPath("$.paths", hasKey("/api/v1/check-runs")))
                .andExpect(jsonPath("$.paths", hasKey("/api/v1/datasets/{id}/lineage")))
                .andExpect(jsonPath("$.paths", hasKey("/api/v1/issues/{id}")))
                .andExpect(jsonPath("$.paths", hasKey("/api/v1/approvals/{id}/decision")))
                .andExpect(jsonPath("$.paths", hasKey("/api/v1/admin/integration-messages")))
                .andExpect(jsonPath("$.paths", hasKey("/api/v1/people")));
    }

    @Test
    void healthProbesArePublic() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    @Test
    void apiNeedsAToken() throws Exception {
        mvc.perform(get("/api/v1/issues")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/dev-personas")).andExpect(status().isOk());
    }
}
