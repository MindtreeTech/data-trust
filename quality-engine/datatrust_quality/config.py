"""Engine settings from environment variables (docs/CONTRACT.md section 3)."""
from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path


def _find_rules_dir() -> str:
    """RULES_DIR, else the nearest quality-rules folder above the working directory or this package."""
    env = os.environ.get("RULES_DIR")
    if env:
        return env
    for start in (Path.cwd(), Path(__file__).resolve().parent):
        for folder in (start, *start.parents):
            candidate = folder / "quality-rules"
            if (candidate / "schema.json").is_file():
                return str(candidate)
    return "/app/quality-rules"


@dataclass(frozen=True)
class Settings:
    mode: str = "local"                       # local | databricks
    api_url: str = "http://backend:8080"
    api_prefix: str = "/api/v1"
    auth: str = "dev"                         # dev | msi | service-credential
    service_credential: str = ""              # Databricks: UC service credential, e.g. dt-dev-quality
    dev_persona: str = "pipeline"
    api_audience: str = ""
    rules_dir: str = field(default_factory=_find_rules_dir)
    db_host: str = "sqlserver"
    db_port: int = 1433
    estate_db: str = "DataTrustEstate"
    estate_user: str = "dt_scanner"
    estate_password: str = ""
    estate_catalog: str = "estate"            # databricks: Unity Catalog catalog holding the monitored tables
    estate_files: str = "/data/estate"
    lake_root: str = "/data/lake"
    interval_seconds: int = 300
    startup_timeout_seconds: int = 600
    http_timeout_seconds: int = 30
    git_commit: str = ""
    sample_rows: int = 20

    @staticmethod
    def from_env() -> "Settings":
        e = os.environ.get
        mode = e("ENGINE_MODE", "local").lower()
        return Settings(
            mode=mode,
            api_url=e("DT_API_URL", "http://backend:8080").rstrip("/"),
            api_prefix=e("DT_API_PREFIX", "/api/v1"),
            auth=e("ENGINE_AUTH", {"local": "dev", "databricks": "service-credential"}.get(mode, "msi")).lower(),
            service_credential=e("SERVICE_CREDENTIAL", ""),
            dev_persona=e("ENGINE_DEV_PERSONA", "pipeline"),
            api_audience=e("ENTRA_API_AUDIENCE", ""),
            db_host=e("DT_DB_HOST", "sqlserver"),
            db_port=int(e("DT_DB_PORT", "1433")),
            estate_db=e("DT_ESTATE_DB", "DataTrustEstate"),
            estate_user=e("DT_ESTATE_USER", "dt_scanner"),
            estate_password=e("DT_ESTATE_PASSWORD", ""),
            estate_catalog=e("ESTATE_CATALOG", "estate"),
            estate_files=e("ESTATE_FILES", "/data/estate"),
            lake_root=e("LAKE_ROOT", "/data/lake").rstrip("/"),
            interval_seconds=int(e("ENGINE_INTERVAL_SECONDS", "300")),
            startup_timeout_seconds=int(e("ENGINE_STARTUP_TIMEOUT_SECONDS", "600")),
            http_timeout_seconds=int(e("ENGINE_HTTP_TIMEOUT_SECONDS", "30")),
            git_commit=e("GIT_COMMIT", ""),
            sample_rows=min(20, int(e("ENGINE_SAMPLE_ROWS", "20"))),
        )
