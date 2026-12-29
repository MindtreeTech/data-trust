"""API client with mocked HTTP (responses)."""
import json

import pytest
import requests
import responses

from datatrust_quality.api import ApiError, DataTrustClient, DevTokenProvider, RetryPolicy

BASE = "http://backend:8080"
TOKEN_URL = f"{BASE}/api/v1/auth/dev-token"


def fast_policy(budget=60.0):
    clock = {"t": 0.0}

    def sleep(d):
        clock["t"] += d
    return RetryPolicy(max_elapsed=budget, base=1, cap=4, sleep=sleep, clock=lambda: clock["t"])


def client(policy=None):
    policy = policy or fast_policy()
    return DataTrustClient(BASE, DevTokenProvider(BASE, "pipeline", policy=policy), policy=policy)


def add_token(token="t1", expires="2099-01-01T00:00:00Z"):
    responses.add(responses.POST, TOKEN_URL, json={"token": token, "expiresAt": expires})


@responses.activate
def test_dev_token_is_requested_for_pipeline_persona_and_cached():
    add_token()
    responses.add(responses.POST, f"{BASE}/api/v1/rules/sync",
                  json={"created": 2, "versioned": 0, "deactivated": 0, "unchanged": 0})
    responses.add(responses.POST, f"{BASE}/api/v1/check-runs",
                  json={"accepted": 1, "blockPublication": ["gold.fact_vendor_spend"], "issuesCreated": ["DQ-1043"]})
    c = client()
    assert c.sync_rules({"gitCommit": "abc", "rules": []})["created"] == 2
    assert c.post_check_runs({"runId": "r", "results": []})["blockPublication"] == ["gold.fact_vendor_spend"]
    token_calls = [x for x in responses.calls if x.request.url == TOKEN_URL]
    assert len(token_calls) == 1
    assert json.loads(token_calls[0].request.body) == {"persona": "pipeline"}
    assert responses.calls[1].request.headers["Authorization"] == "Bearer t1"


@responses.activate
def test_expired_token_is_refreshed():
    add_token("old", "2000-01-01T00:00:00Z")
    add_token("new")
    p = DevTokenProvider(BASE, policy=fast_policy())
    assert p.token() == "old"
    assert p.token() == "new"


@responses.activate
def test_retries_while_backend_starts():
    responses.add(responses.POST, TOKEN_URL, body=requests.ConnectionError("refused"))
    responses.add(responses.POST, TOKEN_URL, status=503)
    add_token()
    responses.add(responses.POST, f"{BASE}/api/v1/rules/sync", status=502)
    responses.add(responses.POST, f"{BASE}/api/v1/rules/sync", json={"created": 1})
    assert client().sync_rules({})["created"] == 1


@responses.activate
def test_gives_up_after_budget():
    responses.add(responses.POST, TOKEN_URL, body=requests.ConnectionError("refused"))
    with pytest.raises(ApiError, match="gave up"):
        DevTokenProvider(BASE, policy=fast_policy(budget=10)).token()


@responses.activate
def test_persistent_5xx_returns_error():
    add_token()
    responses.add(responses.POST, f"{BASE}/api/v1/check-runs", status=500, body="oops")
    with pytest.raises(ApiError) as err:
        client(fast_policy(budget=5)).post_check_runs({})
    assert err.value.status == 500


@responses.activate
def test_401_refreshes_token_once():
    add_token("t1")
    add_token("t2")
    responses.add(responses.POST, f"{BASE}/api/v1/check-runs", status=401)
    responses.add(responses.POST, f"{BASE}/api/v1/check-runs", json={"accepted": 0})
    assert client().post_check_runs({})["accepted"] == 0
    assert responses.calls[-1].request.headers["Authorization"] == "Bearer t2"


@responses.activate
def test_4xx_problem_json_raises_without_retry():
    add_token()
    responses.add(responses.POST, f"{BASE}/api/v1/rules/sync", status=403,
                  json={"title": "Forbidden"}, content_type="application/problem+json")
    with pytest.raises(ApiError) as err:
        client().sync_rules({})
    assert err.value.status == 403
    assert len([c for c in responses.calls if c.request.url.endswith("/rules/sync")]) == 1


@responses.activate
def test_rule_versions():
    add_token()
    responses.add(responses.GET, f"{BASE}/api/v1/rules", json=[
        {"ruleKey": "a", "version": 2, "active": True}, {"ruleKey": "b", "version": 1, "active": False}])
    assert client().rule_versions() == {"a": 2}


@responses.activate
def test_bad_dev_token_response():
    responses.add(responses.POST, TOKEN_URL, status=404)
    with pytest.raises(ApiError, match="dev token"):
        DevTokenProvider(BASE, policy=fast_policy()).token()


def test_backoff_delays_respect_budget():
    p = fast_policy(budget=20)
    delays = []
    for d in p.delays():
        delays.append(d)
        p.sleep(d)
    assert sum(delays) <= 20
    assert delays and all(d <= 4 * 1.2 for d in delays)


def test_credential_token_provider_caches_and_scopes():
    from datatrust_quality.api import CredentialTokenProvider, api_scope

    class Tok:
        def __init__(self, token, exp):
            self.token, self.expires_on = token, exp

    class Cred:
        def __init__(self):
            self.scopes = []

        def get_token(self, scope):
            self.scopes.append(scope)
            return Tok(f"t{len(self.scopes)}", 1000)

    now = {"t": 0}
    cred = Cred()
    p = CredentialTokenProvider(cred, "api://datatrust-dev", clock=lambda: now["t"])
    assert p.token() == "t1" and p.token() == "t1"
    now["t"] = 900                      # within 120 s of expiry -> refresh
    assert p.token() == "t2"
    assert cred.scopes == ["api://datatrust-dev/.default"] * 2
    assert api_scope("api://x/.default") == "api://x/.default"
    with pytest.raises(ValueError):
        api_scope("")
