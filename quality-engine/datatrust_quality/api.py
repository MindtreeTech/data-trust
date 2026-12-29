"""DataTrust API client: rules sync and check-run posting, with token handling and retry/backoff.

Auth (CONTRACT section 7): local -> POST /auth/dev-token {"persona":"pipeline"}; Azure -> managed identity token for
ENTRA_API_AUDIENCE: on Databricks through the Unity Catalog service credential dt-<env>-quality
(dbutils.credentials.getServiceCredentialsProvider), elsewhere through azure-identity. Connection errors, 429 and 5xx are retried with exponential backoff,
so the engine can start before the backend is up.
"""
from __future__ import annotations

import logging
import random
import time
from datetime import datetime, timedelta, timezone
from typing import Any, Callable

import requests

log = logging.getLogger(__name__)

RETRY_STATUS = {429, 500, 502, 503, 504}


class ApiError(RuntimeError):
    def __init__(self, message: str, status: int | None = None, body: str = ""):
        super().__init__(message)
        self.status = status
        self.body = body


class RetryPolicy:
    def __init__(self, max_elapsed: float = 300.0, base: float = 1.0, cap: float = 30.0,
                 sleep: Callable[[float], None] = time.sleep, clock: Callable[[], float] = time.monotonic):
        self.max_elapsed, self.base, self.cap, self.sleep, self.clock = max_elapsed, base, cap, sleep, clock

    def delays(self):
        """Yield back-off delays until the time budget is spent."""
        start = self.clock()
        attempt = 0
        while True:
            delay = min(self.cap, self.base * (2 ** attempt)) * (0.8 + 0.4 * random.random())
            if self.clock() - start + delay > self.max_elapsed:
                return
            yield delay
            attempt += 1


def _send(session: requests.Session, method: str, url: str, policy: RetryPolicy, timeout: float,
          **kwargs: Any) -> requests.Response:
    delays = policy.delays()
    while True:
        try:
            resp = session.request(method, url, timeout=timeout, **kwargs)
            if resp.status_code not in RETRY_STATUS:
                return resp
            reason = f"HTTP {resp.status_code}"
        except (requests.ConnectionError, requests.Timeout) as exc:
            resp, reason = None, f"{type(exc).__name__}"
        delay = next(delays, None)
        if delay is None:
            if resp is not None:
                return resp
            raise ApiError(f"{method} {url} failed: {reason} (gave up after retries)")
        log.warning("%s %s: %s, retrying in %.1fs", method, url, reason, delay)
        policy.sleep(delay)


class DevTokenProvider:
    """AUTH_MODE=dev backends only: exchanges a persona for an HS256 token and caches it until shortly before expiry."""

    def __init__(self, base_url: str, persona: str = "pipeline", session: requests.Session | None = None,
                 policy: RetryPolicy | None = None, timeout: float = 30, prefix: str = "/api/v1"):
        self.url = f"{base_url}{prefix}/auth/dev-token"
        self.persona = persona
        self.session = session or requests.Session()
        self.policy = policy or RetryPolicy()
        self.timeout = timeout
        self._token: str | None = None
        self._expires: datetime = datetime.min.replace(tzinfo=timezone.utc)

    def token(self, force: bool = False) -> str:
        now = datetime.now(timezone.utc)
        if force or not self._token or now >= self._expires - timedelta(seconds=60):
            resp = _send(self.session, "POST", self.url, self.policy, self.timeout, json={"persona": self.persona})
            if resp.status_code != 200:
                raise ApiError(f"dev token request failed: HTTP {resp.status_code}", resp.status_code, resp.text[:500])
            body = resp.json()
            self._token = body["token"]
            try:
                self._expires = datetime.fromisoformat(str(body.get("expiresAt", "")).replace("Z", "+00:00"))
                if self._expires.tzinfo is None:
                    self._expires = self._expires.replace(tzinfo=timezone.utc)
            except ValueError:
                self._expires = now + timedelta(minutes=10)
        return self._token


def api_scope(audience: str) -> str:
    if not audience:
        raise ValueError("ENTRA_API_AUDIENCE (api_audience) is required for managed-identity auth")
    return audience if audience.endswith("/.default") else f"{audience.rstrip('/')}/.default"


class CredentialTokenProvider:
    """Wraps any azure-core style credential (get_token(scope) -> AccessToken with .token and .expires_on)."""

    def __init__(self, credential, audience: str, clock=time.time):
        self.scope = api_scope(audience)
        self.credential = credential
        self.clock = clock
        self._token = None

    def token(self, force: bool = False) -> str:
        if force or self._token is None or self._token.expires_on - 120 < self.clock():
            self._token = self.credential.get_token(self.scope)
        return self._token.token


def service_credential_provider(name: str, audience: str) -> CredentialTokenProvider:  # pragma: no cover
    """Databricks: the managed identity behind Unity Catalog service credential `name` (e.g. dt-dev-quality)."""
    if not name:
        raise ValueError("SERVICE_CREDENTIAL is required for ENGINE_AUTH=service-credential")
    from pyspark.dbutils import DBUtils  # noqa: PLC0415
    from pyspark.sql import SparkSession  # noqa: PLC0415
    dbutils = DBUtils(SparkSession.builder.getOrCreate())
    return CredentialTokenProvider(dbutils.credentials.getServiceCredentialsProvider(name), audience)


class ManagedIdentityTokenProvider:  # pragma: no cover - needs Azure
    """Container Apps / VM managed identity (DefaultAzureCredential, user-assigned via AZURE_CLIENT_ID)."""

    def __init__(self, audience: str, client_id: str | None = None):
        from azure.identity import DefaultAzureCredential  # noqa: PLC0415
        self.scope = api_scope(audience)
        self.credential = DefaultAzureCredential(managed_identity_client_id=client_id)
        self._token = None

    def token(self, force: bool = False) -> str:
        if force or self._token is None or self._token.expires_on - 120 < time.time():
            self._token = self.credential.get_token(self.scope)
        return self._token.token


class DataTrustClient:
    def __init__(self, base_url: str, token_provider: Any, session: requests.Session | None = None,
                 prefix: str = "/api/v1", policy: RetryPolicy | None = None, timeout: float = 30):
        self.base = f"{base_url.rstrip('/')}{prefix}"
        self.tokens = token_provider
        self.session = session or requests.Session()
        self.policy = policy or RetryPolicy()
        self.timeout = timeout

    def _call(self, method: str, path: str, **kwargs: Any) -> Any:
        url = f"{self.base}{path}"
        for attempt in (1, 2):
            headers = {"Authorization": f"Bearer {self.tokens.token(force=attempt == 2)}",
                       "Accept": "application/json"}
            resp = _send(self.session, method, url, self.policy, self.timeout, headers=headers, **kwargs)
            if resp.status_code == 401 and attempt == 1:
                log.info("401 from %s, refreshing token", path)
                continue
            if resp.status_code >= 400:
                raise ApiError(f"{method} {path}: HTTP {resp.status_code}", resp.status_code, resp.text[:1000])
            return resp.json() if resp.content else {}
        raise AssertionError("unreachable")

    def sync_rules(self, payload: dict) -> dict:
        return self._call("POST", "/rules/sync", json=payload)

    def post_check_runs(self, payload: dict) -> dict:
        return self._call("POST", "/check-runs", json=payload)

    def rule_versions(self) -> dict[str, int]:
        """ruleKey -> active version (GET /rules). Best effort: the backend resolves a null ruleVersion itself."""
        body = self._call("GET", "/rules")
        items = body.get("items", []) if isinstance(body, dict) else body
        return {r["ruleKey"]: int(r["version"]) for r in items if r.get("active", True) and "version" in r}
