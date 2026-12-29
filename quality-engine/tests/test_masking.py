from datetime import date, datetime, timezone
from decimal import Decimal

import numpy as np
import pandas as pd

from datatrust_quality.masking import MASK, json_safe, mask_rows


def test_mask_columns_and_personal_names_are_masked():
    rows = [{"customer_id": "C1", "email": "a@b.com", "Customer_Name": "Alex", "phone": None, "notes": "x",
             "contact_email": "z@y.com"}]
    (out,) = mask_rows(rows, mask_columns=["notes"])
    assert out["customer_id"] == "C1"
    assert out["email"] == MASK and out["Customer_Name"] == MASK and out["contact_email"] == MASK
    assert out["notes"] == MASK
    assert out["phone"] is None  # missing stays missing


def test_hash_columns():
    (out,) = mask_rows([{"bank_bsb": "062000", "x": 1}], hash_columns=["bank_bsb"])
    assert out["bank_bsb"].startswith("sha256:") and len(out["bank_bsb"]) == 23
    assert "062000" not in out["bank_bsb"]
    again = mask_rows([{"bank_bsb": "062000"}], hash_columns=["BANK_BSB"])[0]["bank_bsb"]
    assert again == out["bank_bsb"]  # deterministic, so samples stay joinable


def test_at_most_20_rows():
    assert len(mask_rows([{"a": i} for i in range(100)])) == 20
    assert len(mask_rows([{"a": i} for i in range(100)], max_rows=5)) == 5
    assert len(mask_rows([{"a": i} for i in range(100)], max_rows=500)) == 20


def test_json_safe_values():
    assert json_safe(Decimal("1.50")) == 1.5
    assert json_safe(float("nan")) is None
    assert json_safe(np.int64(3)) == 3 and isinstance(json_safe(np.int64(3)), int)
    assert json_safe(pd.Timestamp("2026-01-01 10:00")) == "2026-01-01T10:00:00Z"
    assert json_safe(pd.NaT) is None
    assert json_safe(datetime(2026, 1, 1, 10, tzinfo=timezone.utc)) == "2026-01-01T10:00:00Z"
    assert json_safe(date(2026, 1, 2)) == "2026-01-02"
    assert json_safe(b"\x01") == "01"
