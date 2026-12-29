package com.datatrust;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end against SQL Server 2022 (Testcontainers): Flyway schema + seed, dev tokens, the five screens' data and
 * the main write paths. Skipped when Docker is not available; runs in CI.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DataTrustApiIT {

    @Container
    static final MSSQLServerContainer SQL = new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-latest")
            .acceptLicense();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("dt.db.url", () -> SQL.getJdbcUrl() + ";trustServerCertificate=true");
        r.add("dt.db.user", SQL::getUsername);
        r.add("dt.db.password", SQL::getPassword);
        r.add("dt.auth.mode", () -> "dev");
        r.add("dt.seed.enabled", () -> "true");
    }

    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;
    final JsonMapper json = JsonMapper.builder().build();

    RestClient client(String persona) {
        RestClient anon = RestClient.create("http://localhost:" + port + "/api/v1");
        String body = anon.post().uri("/auth/dev-token").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("persona", persona)).retrieve().body(String.class);
        String token = json.readTree(body).path("token").asString();
        return RestClient.builder().baseUrl("http://localhost:" + port + "/api/v1")
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token).build();
    }

    JsonNode getJson(RestClient c, String uri) {
        return json.readTree(c.get().uri(uri).retrieve().body(String.class));
    }

    @Test
    @Order(1)
    void catalogueSearchShowsMockRows() {
        JsonNode res = getJson(client("consumer"), "/search?q=vendor&size=50");
        assertThat(res.path("total").asInt()).isGreaterThan(0);
        boolean found = false;
        for (JsonNode item : res.path("items")) {
            if ("gold.fact_vendor_spend".equals(item.path("qualifiedName").asString())) {
                found = true;
                assertThat(item.path("qualityScore").asDouble()).isEqualTo(98.0);
                assertThat(item.path("certification").asString()).isEqualTo("CERTIFIED");
                assertThat(item.path("owner").asString()).isEqualTo("Finance Data");
                assertThat(item.path("freshnessHours").asInt()).isEqualTo(2);
            }
        }
        assertThat(found).isTrue();
        assertThat(res.path("facets").path("domain").isArray()).isTrue();
    }

    @Test
    @Order(2)
    void restrictedDatasetsAreHiddenFromConsumers() {
        assertThatThrownBy(() -> client("consumer").get().uri("/datasets/gold.dim_customer").retrieve().body(String.class))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
        JsonNode d = getJson(client("steward"), "/datasets/gold.dim_customer");
        assertThat(d.path("sensitiveFields").toString()).contains("email");
    }

    @Test
    @Order(3)
    void financeScorecardMatchesTheDesign() {
        JsonNode s = getJson(client("owner"), "/domains/FIN/scorecard?days=180");
        assertThat(s.path("overallScore").asDouble()).isEqualTo(93.0);
        assertThat(s.path("target").asDouble()).isEqualTo(95.0);
        assertThat(s.path("criticalFailures").asInt()).isEqualTo(3);
        assertThat(s.path("criticalPastSla").asInt()).isEqualTo(2);
        List<String> checks = new java.util.ArrayList<>();
        s.path("failingChecks").forEach(f -> checks.add(f.path("check").asString() + " | " + f.path("result").asString()));
        assertThat(checks).containsExactly("Total matches SAP ledger | 0.34% difference",
                "Late data under 2 hours | 3 h 12 min", "Tax ID is unique | 14 duplicates", "Valid currency code | 22 rows");
        assertThat(s.path("trend").size()).isGreaterThan(100);
    }

    @Test
    @Order(4)
    void lineageAndImpact() {
        JsonNode g = getJson(client("engineer"), "/datasets/gold.fact_vendor_spend/lineage?depth=2");
        List<String> names = new java.util.ArrayList<>();
        g.path("nodes").forEach(n -> names.add(n.path("name").asString()));
        assertThat(names).contains("SAP BKPF, BSEG", "Oracle invoices", "Vendor master", "silver.invoice_line",
                "silver.vendor", "gold.fact_vendor_spend", "Spend report", "Supplier scorecard");
        JsonNode impact = getJson(client("engineer"), "/datasets/gold.fact_vendor_spend/impact");
        assertThat(impact.get(0).path("asset").asString()).isEqualTo("Spend report");
        assertThat(impact.get(0).path("users30d").asInt()).isEqualTo(184);
    }

    @Test
    @Order(5)
    void issuesScreen() {
        JsonNode page = getJson(client("owner"), "/issues?status=open&size=50");
        assertThat(page.path("items").get(0).path("id").asString()).isIn("DQ-1042", "DQ-1039", "DQ-1037");
        String firstPast = null;
        for (JsonNode i : page.path("items")) {
            if ("DQ-1042".equals(i.path("id").asString())) {
                firstPast = i.path("slaText").asString();
            }
        }
        assertThat(firstPast).isEqualTo("Past by 3 h");
        assertThatThrownBy(() -> client("owner").patch().uri("/issues/DQ-1042").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", "RESOLVED")).retrieve().body(String.class))
                .isInstanceOfSatisfying(HttpClientErrorException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(422));
    }

    @Test
    @Order(6)
    void approvals() {
        JsonNode mine = getJson(client("owner"), "/approvals?mine=true");
        assertThat(mine.size()).isEqualTo(4);
        assertThatThrownBy(() -> client("engineer").post().uri("/approvals/AR-1003/decision")
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("decision", "APPROVE")).retrieve().body(String.class))
                .isInstanceOf(HttpClientErrorException.Forbidden.class)
                .hasMessageContaining("The requester cannot approve their own change.");
        String approved = client("owner").post().uri("/approvals/AR-1002/decision").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("decision", "APPROVE", "reason", "Checks met")).retrieve().body(String.class);
        assertThat(json.readTree(approved).path("status").asString()).isEqualTo("APPROVED");
        assertThat(getJson(client("owner"), "/datasets/silver.sap_invoice_line").path("certification").asString())
                .isEqualTo("CERTIFIED");
        assertThatThrownBy(() -> client("owner").post().uri("/approvals/AR-1002/decision")
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("decision", "REJECT", "reason", "x"))
                .retrieve().body(String.class)).isInstanceOf(HttpClientErrorException.Conflict.class);
    }

    @Test
    @Order(7)
    void criticalCheckFailureSuspendsCertificationAndRaisesIssue() {
        String body = """
                {"runId":"it-1","results":[{"ruleKey":"fin.vendor_spend.invoice_id_not_null","ruleVersion":null,
                 "dataset":"gold.fact_vendor_spend","startedAt":"%s","finishedAt":"%s","status":"FAILED",
                 "observedValue":"12","expectedValue":"0","failedRowCount":12,"totalRowCount":48210334,
                 "resultText":"12 rows missing invoice ID","maskedSample":[{"invoice_id":null,"approver_email":"x@y.example"}]}]}
                """.formatted(Instant.now().minusSeconds(5), Instant.now());
        String res = client("pipeline").post().uri("/check-runs").contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().body(String.class);
        JsonNode r = json.readTree(res);
        assertThat(r.path("accepted").asInt()).isEqualTo(1);
        assertThat(r.path("blockPublication").toString()).contains("gold.fact_vendor_spend");
        assertThat(r.path("issuesCreated").get(0).asString()).isEqualTo("DQ-1043");
        assertThat(getJson(client("owner"), "/datasets/gold.fact_vendor_spend").path("certification").asString())
                .isEqualTo("SUSPENDED");
        String sample = jdbc.sql("SELECT TOP 1 sample_json FROM dt.check_run_sample ORDER BY check_run_id DESC")
                .query(String.class).single();
        assertThat(sample).contains("***").doesNotContain("x@y.example");
        JsonNode messages = getJson(client("admin"), "/admin/integration-messages?channel=SERVICENOW");
        assertThat(messages.path("total").asInt()).isGreaterThan(0);
    }

    @Test
    @Order(8)
    void checkRunIsAppendOnly() {
        assertThatThrownBy(() -> jdbc.sql("UPDATE dt.check_run SET status = 'PASSED'").update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM dt.check_run").update())
                .hasMessageContaining("append-only");
    }

    @Test
    @Order(9)
    void requesterAndApproverMustDifferInTheDatabase() {
        assertThatThrownBy(() -> jdbc.sql("UPDATE dt.approval_request SET approver_person_id = requested_by WHERE id = 'AR-1001'")
                .update()).hasMessageContaining("ck_approval_requester_not_approver");
    }
}
