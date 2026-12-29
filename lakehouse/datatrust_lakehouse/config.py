"""Lakehouse settings from environment variables (docs/CONTRACT.md sections 3 and 9)."""
from __future__ import annotations

import os
from dataclasses import dataclass

# Scoring weights (CONTRACT section 6, FR-4); keep in step with dt.quality.weights.* in the backend.
WEIGHTS = {"COMPLETENESS": 25, "ACCURACY": 30, "TIMELINESS": 20, "UNIQUENESS": 15, "VALIDITY": 10}
DIMENSIONS = tuple(WEIGHTS)

BRONZE_RETENTION_DAYS = 730          # design section 6: Bronze retained for 2 years
LANDING_SAMPLE_RETENTION_DAYS = 30   # design section 10: failure samples expire after 30 days
VACUUM_RETAIN_HOURS = 168


def on_databricks() -> bool:
    return "DATABRICKS_RUNTIME_VERSION" in os.environ


@dataclass(frozen=True)
class Settings:
    mode: str = "local"                     # local | databricks
    lake_root: str = "/data/lake"
    catalog: str = "dt_dev"                 # Unity Catalog catalog (databricks mode)
    db_host: str = "sqlserver"
    db_port: int = 1433
    db_name: str = "DataTrust"
    db_user: str = "dt_lake"
    db_password: str = ""
    db_encrypt: bool = False
    db_auth: str = "sql"                    # sql | msi (container managed identity) | service-credential (Databricks)
    service_credential: str = ""            # Databricks: UC service credential, e.g. dt-dev-lakehouse
    interval_seconds: int = 600
    jars_dir: str = "/opt/spark-jars"
    driver_memory: str = "1g"
    freshness_window_hours: float = 3.0     # platform check: engine results must be newer than this
    consistency_tolerance: float = 0.5      # platform check: Gold vs dt.quality_score (points)
    dim_date_start: str = "2024-01-01"
    dim_date_end: str = "2028-12-31"

    @staticmethod
    def from_env() -> "Settings":
        e = os.environ.get
        mode = e("LAKEHOUSE_MODE", "databricks" if on_databricks() else "local").lower()
        return Settings(
            mode=mode,
            lake_root=e("LAKE_ROOT", "/data/lake").rstrip("/"),
            catalog=e("LAKEHOUSE_CATALOG", e("CATALOG", "dt_dev")),
            db_host=e("DT_DB_HOST", "sqlserver"),
            db_port=int(e("DT_DB_PORT", "1433")),
            db_name=e("DT_DB_NAME", "DataTrust"),
            db_user=e("DT_LAKE_DB_USER", "dt_lake"),
            db_password=e("DT_LAKE_DB_PASSWORD", ""),
            db_encrypt=e("DT_DB_ENCRYPT", "false" if mode == "local" else "true").lower() == "true",
            db_auth=e("DT_DB_AUTH", "service-credential" if mode == "databricks" else "sql").lower(),
            service_credential=e("SERVICE_CREDENTIAL", ""),
            interval_seconds=int(e("LAKEHOUSE_INTERVAL_SECONDS", "600")),
            jars_dir=e("SPARK_JARS_DIR", "/opt/spark-jars"),
            driver_memory=e("SPARK_DRIVER_MEMORY", "1g"),
            freshness_window_hours=float(e("PLATFORM_FRESHNESS_HOURS", "3")),
            consistency_tolerance=float(e("PLATFORM_CONSISTENCY_TOLERANCE", "0.5")),
        )

    def jdbc_url(self) -> str:
        url = (f"jdbc:sqlserver://{self.db_host}:{self.db_port};databaseName={self.db_name};"
               f"encrypt={'true' if self.db_encrypt else 'false'};"
               f"trustServerCertificate={'false' if self.db_encrypt else 'true'};applicationName=datatrust-lakehouse")
        if self.db_auth == "msi":
            client_id = os.environ.get("AZURE_CLIENT_ID", "")
            url += ";authentication=ActiveDirectoryManagedIdentity" + (f";msiClientId={client_id}" if client_id else "")
        return url
