-- DataTrust application schema (contract section 5). Schemas dt and audit are created by Flyway (spring.flyway.schemas).
-- All timestamps are UTC (datetime2).

CREATE TABLE dt.person (
    id            VARCHAR(40)    NOT NULL CONSTRAINT pk_person PRIMARY KEY,
    display_name  NVARCHAR(200)  NOT NULL,
    email         VARCHAR(200)   NULL,
    team          NVARCHAR(100)  NULL,
    entra_oid     VARCHAR(64)    NULL
);
CREATE UNIQUE INDEX ux_person_entra_oid ON dt.person (entra_oid) WHERE entra_oid IS NOT NULL;

CREATE TABLE dt.domain (
    code             VARCHAR(10)   NOT NULL CONSTRAINT pk_domain PRIMARY KEY,
    name             NVARCHAR(100) NOT NULL,
    owner_person_id  VARCHAR(40)   NULL CONSTRAINT fk_domain_owner REFERENCES dt.person (id),
    score_target     DECIMAL(5, 1) NOT NULL CONSTRAINT df_domain_target DEFAULT 95
);

CREATE TABLE dt.dataset_profile (
    id                        VARCHAR(36)    NOT NULL CONSTRAINT pk_dataset_profile PRIMARY KEY,
    purview_guid              VARCHAR(64)    NULL,
    qualified_name            VARCHAR(256)   NOT NULL CONSTRAINT ux_dataset_qualified_name UNIQUE,
    name                      NVARCHAR(200)  NOT NULL,
    description               NVARCHAR(2000) NULL,
    domain_code               VARCHAR(10)    NOT NULL CONSTRAINT fk_dataset_domain REFERENCES dt.domain (code),
    owner_person_id           VARCHAR(40)    NOT NULL CONSTRAINT fk_dataset_owner REFERENCES dt.person (id),
    steward_person_id         VARCHAR(40)    NOT NULL CONSTRAINT fk_dataset_steward REFERENCES dt.person (id),
    owner_team                NVARCHAR(100)  NULL,
    source_system             VARCHAR(40)    NOT NULL,
    layer                     VARCHAR(20)    NOT NULL,
    asset_type                VARCHAR(20)    NOT NULL,
    classification            VARCHAR(20)    NOT NULL CONSTRAINT df_dataset_class DEFAULT 'INTERNAL',
    row_count                 BIGINT         NULL,
    last_load_at              DATETIME2(3)   NULL,
    freshness_sla_hours       INT            NULL,
    certification_status      VARCHAR(20)    NOT NULL CONSTRAINT df_dataset_cert DEFAULT 'NOT_CERTIFIED',
    certified_at              DATETIME2(3)   NULL,
    certified_by              VARCHAR(40)    NULL,
    certification_expires_at  DATETIME2(3)   NULL,
    updated_at                DATETIME2(3)   NOT NULL CONSTRAINT df_dataset_updated DEFAULT SYSUTCDATETIME(),
    CONSTRAINT ck_dataset_source CHECK (source_system IN ('Snowflake', 'Azure SQL', 'ADLS', 'Databricks', 'Power BI')),
    CONSTRAINT ck_dataset_layer CHECK (layer IN ('bronze', 'silver', 'gold', 'report', 'source')),
    CONSTRAINT ck_dataset_asset_type CHECK (asset_type IN ('table', 'view', 'file', 'report')),
    CONSTRAINT ck_dataset_classification CHECK (classification IN ('PUBLIC', 'INTERNAL', 'CONFIDENTIAL', 'RESTRICTED')),
    CONSTRAINT ck_dataset_certification CHECK (certification_status IN ('CERTIFIED', 'IN_REVIEW', 'NOT_CERTIFIED', 'SUSPENDED'))
);
CREATE INDEX ix_dataset_domain ON dt.dataset_profile (domain_code);

CREATE TABLE dt.dataset_column (
    dataset_id      VARCHAR(36)    NOT NULL CONSTRAINT fk_column_dataset REFERENCES dt.dataset_profile (id),
    name            VARCHAR(128)   NOT NULL,
    ordinal         INT            NOT NULL CONSTRAINT df_column_ordinal DEFAULT 0,
    data_type       VARCHAR(64)    NOT NULL,
    description     NVARCHAR(1000) NULL,
    classification  VARCHAR(20)    NOT NULL CONSTRAINT df_column_class DEFAULT 'INTERNAL',
    is_personal     BIT            NOT NULL CONSTRAINT df_column_personal DEFAULT 0,
    CONSTRAINT pk_dataset_column PRIMARY KEY (dataset_id, name)
);

CREATE TABLE dt.glossary_term (
    id                 VARCHAR(40)    NOT NULL CONSTRAINT pk_glossary_term PRIMARY KEY,
    term               NVARCHAR(200)  NOT NULL,
    definition         NVARCHAR(2000) NOT NULL,
    domain_code        VARCHAR(10)    NULL CONSTRAINT fk_term_domain REFERENCES dt.domain (code),
    steward_person_id  VARCHAR(40)    NULL CONSTRAINT fk_term_steward REFERENCES dt.person (id)
);

CREATE TABLE dt.glossary_term_dataset (
    term_id     VARCHAR(40) NOT NULL CONSTRAINT fk_gtd_term REFERENCES dt.glossary_term (id),
    dataset_id  VARCHAR(36) NOT NULL CONSTRAINT fk_gtd_dataset REFERENCES dt.dataset_profile (id),
    CONSTRAINT pk_glossary_term_dataset PRIMARY KEY (term_id, dataset_id)
);

CREATE TABLE dt.lineage_node (
    id          VARCHAR(80)   NOT NULL CONSTRAINT pk_lineage_node PRIMARY KEY,
    name        NVARCHAR(200) NOT NULL,
    node_type   VARCHAR(20)   NOT NULL,
    subtitle    NVARCHAR(200) NULL,
    dataset_id  VARCHAR(36)   NULL CONSTRAINT fk_lineage_node_dataset REFERENCES dt.dataset_profile (id),
    CONSTRAINT ck_lineage_node_type CHECK (node_type IN ('source', 'job', 'dataset', 'report'))
);
CREATE INDEX ix_lineage_node_dataset ON dt.lineage_node (dataset_id);

CREATE TABLE dt.lineage_edge (
    from_node_id  VARCHAR(80) NOT NULL CONSTRAINT fk_edge_from REFERENCES dt.lineage_node (id),
    to_node_id    VARCHAR(80) NOT NULL CONSTRAINT fk_edge_to REFERENCES dt.lineage_node (id),
    CONSTRAINT pk_lineage_edge PRIMARY KEY (from_node_id, to_node_id)
);

CREATE TABLE dt.downstream_usage (
    id          BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_downstream_usage PRIMARY KEY,
    dataset_id  VARCHAR(36)   NOT NULL CONSTRAINT fk_usage_dataset REFERENCES dt.dataset_profile (id),
    asset_name  NVARCHAR(200) NOT NULL,
    asset_type  NVARCHAR(60)  NOT NULL,
    owner_team  NVARCHAR(100) NULL,
    users_30d   INT           NOT NULL CONSTRAINT df_usage_users DEFAULT 0
);

CREATE TABLE dt.dataset_change (
    id          BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_dataset_change PRIMARY KEY,
    dataset_id  VARCHAR(36)   NOT NULL CONSTRAINT fk_change_dataset REFERENCES dt.dataset_profile (id),
    changed_at  DATETIME2(3)  NOT NULL,
    summary     NVARCHAR(400) NOT NULL
);

CREATE TABLE dt.quality_rule (
    id                  BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_quality_rule PRIMARY KEY,
    rule_key            VARCHAR(200)   NOT NULL,
    version             INT            NOT NULL,
    dataset_id          VARCHAR(36)    NOT NULL CONSTRAINT fk_rule_dataset REFERENCES dt.dataset_profile (id),
    name                NVARCHAR(200)  NOT NULL,
    dimension           VARCHAR(20)    NOT NULL,
    severity            VARCHAR(10)    NOT NULL,
    expectation_type    VARCHAR(100)   NOT NULL,
    config_json         NVARCHAR(MAX)  NULL,
    git_path            VARCHAR(400)   NULL,
    git_commit          VARCHAR(64)    NULL,
    reviewed_by         VARCHAR(100)   NULL,
    active              BIT            NOT NULL CONSTRAINT df_rule_active DEFAULT 1,
    blocks_publication  BIT            NOT NULL CONSTRAINT df_rule_blocks DEFAULT 0,
    created_at          DATETIME2(3)   NOT NULL CONSTRAINT df_rule_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT ux_rule_key_version UNIQUE (rule_key, version),
    CONSTRAINT ck_rule_dimension CHECK (dimension IN ('COMPLETENESS', 'ACCURACY', 'TIMELINESS', 'UNIQUENESS', 'VALIDITY')),
    CONSTRAINT ck_rule_severity CHECK (severity IN ('CRITICAL', 'MEDIUM', 'LOW'))
);
CREATE INDEX ix_rule_dataset ON dt.quality_rule (dataset_id, active);

CREATE TABLE dt.check_run (
    id                BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_check_run PRIMARY KEY,
    run_id            VARCHAR(100)   NOT NULL,
    rule_id           BIGINT         NOT NULL CONSTRAINT fk_check_rule REFERENCES dt.quality_rule (id),
    dataset_id        VARCHAR(36)    NOT NULL CONSTRAINT fk_check_dataset REFERENCES dt.dataset_profile (id),
    started_at        DATETIME2(3)   NOT NULL,
    finished_at       DATETIME2(3)   NOT NULL,
    status            VARCHAR(10)    NOT NULL,
    observed_value    NVARCHAR(400)  NULL,
    expected_value    NVARCHAR(400)  NULL,
    failed_row_count  BIGINT         NULL,
    total_row_count   BIGINT         NULL,
    result_text       NVARCHAR(1000) NULL,
    check_score       DECIMAL(5, 1)  NOT NULL,
    sample_expires_at DATETIME2(3)   NULL,
    CONSTRAINT ck_check_status CHECK (status IN ('PASSED', 'FAILED', 'ERROR')),
    CONSTRAINT ck_check_score CHECK (check_score BETWEEN 0 AND 100)
);
CREATE INDEX ix_check_run_dataset ON dt.check_run (dataset_id, finished_at);
CREATE INDEX ix_check_run_rule ON dt.check_run (rule_id, finished_at);
GO

-- check_run is append-only: any UPDATE or DELETE raises an error.
CREATE TRIGGER dt.trg_check_run_append_only ON dt.check_run
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51000, 'dt.check_run is append-only: updates and deletes are not allowed.', 1;
END;
GO

-- Masked failure samples live outside check_run so they can be purged after 30 days.
CREATE TABLE dt.check_run_sample (
    check_run_id  BIGINT        NOT NULL CONSTRAINT pk_check_run_sample PRIMARY KEY
                                CONSTRAINT fk_sample_check_run REFERENCES dt.check_run (id),
    sample_json   NVARCHAR(MAX) NOT NULL,
    expires_at    DATETIME2(3)  NOT NULL
);

CREATE TABLE dt.quality_score (
    dataset_id     VARCHAR(36)   NOT NULL CONSTRAINT fk_score_dataset REFERENCES dt.dataset_profile (id),
    score_date     DATE          NOT NULL,
    completeness   DECIMAL(5, 1) NULL,
    accuracy       DECIMAL(5, 1) NULL,
    timeliness     DECIMAL(5, 1) NULL,
    uniqueness     DECIMAL(5, 1) NULL,
    validity       DECIMAL(5, 1) NULL,
    overall        DECIMAL(5, 1) NULL,
    checks_run     INT           NOT NULL CONSTRAINT df_score_run DEFAULT 0,
    checks_passed  INT           NOT NULL CONSTRAINT df_score_passed DEFAULT 0,
    calculated_at  DATETIME2(3)  NOT NULL CONSTRAINT df_score_calc DEFAULT SYSUTCDATETIME(),
    CONSTRAINT pk_quality_score PRIMARY KEY (dataset_id, score_date)
);

CREATE SEQUENCE dt.issue_seq AS INT START WITH 1001 INCREMENT BY 1;

CREATE TABLE dt.data_issue (
    id                  VARCHAR(20)    NOT NULL CONSTRAINT pk_data_issue PRIMARY KEY,
    title               NVARCHAR(300)  NOT NULL,
    description         NVARCHAR(4000) NULL,
    dataset_id          VARCHAR(36)    NOT NULL CONSTRAINT fk_issue_dataset REFERENCES dt.dataset_profile (id),
    severity            VARCHAR(10)    NOT NULL,
    status              VARCHAR(20)    NOT NULL,
    owner_person_id     VARCHAR(40)    NOT NULL CONSTRAINT fk_issue_owner REFERENCES dt.person (id),
    assignee_person_id  VARCHAR(40)    NULL CONSTRAINT fk_issue_assignee REFERENCES dt.person (id),
    created_by          VARCHAR(40)    NOT NULL,
    created_at          DATETIME2(3)   NOT NULL,
    updated_at          DATETIME2(3)   NOT NULL,
    sla_due_at          DATETIME2(3)   NOT NULL,
    resolved_at         DATETIME2(3)   NULL,
    root_cause          NVARCHAR(2000) NULL,
    origin              VARCHAR(10)    NOT NULL,
    check_run_id        BIGINT         NULL CONSTRAINT fk_issue_check_run REFERENCES dt.check_run (id),
    rule_key            VARCHAR(200)   NULL,
    servicenow_ref      VARCHAR(40)    NULL,
    CONSTRAINT ck_issue_severity CHECK (severity IN ('CRITICAL', 'MEDIUM', 'LOW')),
    CONSTRAINT ck_issue_status CHECK (status IN ('OPEN', 'ASSIGNED', 'INVESTIGATING', 'FIX_IN_TEST', 'WAITING_ON_SOURCE', 'RESOLVED', 'CLOSED')),
    CONSTRAINT ck_issue_origin CHECK (origin IN ('CHECK', 'MANUAL')),
    -- Critical issues require a root cause before they are resolved (design section 5).
    CONSTRAINT ck_issue_critical_root_cause CHECK (severity <> 'CRITICAL' OR status NOT IN ('RESOLVED', 'CLOSED') OR root_cause IS NOT NULL)
);
CREATE INDEX ix_issue_dataset ON dt.data_issue (dataset_id, status);

CREATE TABLE dt.issue_event (
    id           BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_issue_event PRIMARY KEY,
    issue_id     VARCHAR(20)    NOT NULL CONSTRAINT fk_issue_event_issue REFERENCES dt.data_issue (id),
    at           DATETIME2(3)   NOT NULL,
    actor        VARCHAR(40)    NOT NULL,
    from_status  VARCHAR(20)    NULL,
    to_status    VARCHAR(20)    NULL,
    note         NVARCHAR(2000) NULL
);
CREATE INDEX ix_issue_event_issue ON dt.issue_event (issue_id, at);

CREATE SEQUENCE dt.approval_seq AS INT START WITH 1001 INCREMENT BY 1;

CREATE TABLE dt.approval_request (
    id                  VARCHAR(20)    NOT NULL CONSTRAINT pk_approval_request PRIMARY KEY,
    request_type        VARCHAR(20)    NOT NULL,
    dataset_id          VARCHAR(36)    NOT NULL CONSTRAINT fk_approval_dataset REFERENCES dt.dataset_profile (id),
    requested_by        VARCHAR(40)    NOT NULL CONSTRAINT fk_approval_requester REFERENCES dt.person (id),
    requested_at        DATETIME2(3)   NOT NULL,
    summary             NVARCHAR(300)  NOT NULL,
    justification       NVARCHAR(2000) NULL,
    detail_json         NVARCHAR(MAX)  NULL,
    risk                VARCHAR(10)    NOT NULL,
    status              VARCHAR(20)    NOT NULL,
    approver_person_id  VARCHAR(40)    NULL CONSTRAINT fk_approval_approver REFERENCES dt.person (id),
    decided_at          DATETIME2(3)   NULL,
    decision_reason     NVARCHAR(2000) NULL,
    CONSTRAINT ck_approval_type CHECK (request_type IN ('ACCESS', 'CERTIFICATION', 'SCHEMA_CHANGE')),
    CONSTRAINT ck_approval_risk CHECK (risk IN ('LOW', 'MEDIUM', 'HIGH')),
    CONSTRAINT ck_approval_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'INFO_REQUESTED')),
    -- Requester and approver must differ (design section 5).
    CONSTRAINT ck_approval_requester_not_approver CHECK (approver_person_id <> requested_by)
);

CREATE TABLE dt.approval_event (
    id           BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_approval_event PRIMARY KEY,
    approval_id  VARCHAR(20)    NOT NULL CONSTRAINT fk_approval_event_request REFERENCES dt.approval_request (id),
    at           DATETIME2(3)   NOT NULL,
    actor        VARCHAR(40)    NOT NULL,
    from_status  VARCHAR(20)    NULL,
    to_status    VARCHAR(20)    NOT NULL,
    note         NVARCHAR(2000) NULL
);

CREATE TABLE dt.certification_event (
    id          BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_certification_event PRIMARY KEY,
    dataset_id  VARCHAR(36)    NOT NULL CONSTRAINT fk_cert_event_dataset REFERENCES dt.dataset_profile (id),
    at          DATETIME2(3)   NOT NULL,
    event       VARCHAR(20)    NOT NULL,
    actor       VARCHAR(40)    NOT NULL,
    reason      NVARCHAR(1000) NULL,
    score_30d   DECIMAL(5, 1)  NULL,
    CONSTRAINT ck_cert_event CHECK (event IN ('CERTIFIED', 'SUSPENDED', 'RESTORED', 'EXPIRED', 'REVOKED'))
);
CREATE INDEX ix_cert_event_dataset ON dt.certification_event (dataset_id, at);

CREATE TABLE dt.outbox_event (
    id          VARCHAR(36)   NOT NULL CONSTRAINT pk_outbox_event PRIMARY KEY,
    type        VARCHAR(200)  NOT NULL,
    subject     VARCHAR(400)  NOT NULL,
    data_json   NVARCHAR(MAX) NOT NULL,
    created_at  DATETIME2(3)  NOT NULL,
    status      VARCHAR(10)   NOT NULL,
    sent_at     DATETIME2(3)  NULL,
    attempts    INT           NOT NULL CONSTRAINT df_outbox_attempts DEFAULT 0,
    CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING', 'SENT', 'FAILED'))
);
CREATE INDEX ix_outbox_status ON dt.outbox_event (status, created_at);

CREATE TABLE dt.integration_message (
    id            BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_integration_message PRIMARY KEY,
    channel       VARCHAR(20)    NOT NULL,
    subject       NVARCHAR(400)  NOT NULL,
    payload_json  NVARCHAR(MAX)  NOT NULL,
    status        VARCHAR(10)    NOT NULL,
    external_ref  VARCHAR(100)   NULL,
    error         NVARCHAR(1000) NULL,
    created_at    DATETIME2(3)   NOT NULL,
    CONSTRAINT ck_integration_channel CHECK (channel IN ('SERVICENOW', 'TEAMS')),
    CONSTRAINT ck_integration_status CHECK (status IN ('LOGGED', 'SENT', 'FAILED'))
);
CREATE INDEX ix_integration_channel ON dt.integration_message (channel, created_at);

CREATE TABLE audit.audit_log (
    id           BIGINT IDENTITY(1, 1) NOT NULL CONSTRAINT pk_audit_log PRIMARY KEY,
    at           DATETIME2(3)  NOT NULL,
    actor        VARCHAR(40)   NOT NULL,
    action       VARCHAR(60)   NOT NULL,
    entity       VARCHAR(60)   NOT NULL,
    entity_id    VARCHAR(100)  NULL,
    detail_json  NVARCHAR(MAX) NULL
);
CREATE INDEX ix_audit_at ON audit.audit_log (at);
