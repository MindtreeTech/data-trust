"""Mask failing-row samples before they leave the engine (design section 10: failure samples are masked).

* columns in the dataset's `mask_columns`, or whose name looks personal, become "***"
* columns in `hash_columns` become a SHA-256 prefix (joinable, not readable)
* at most 20 rows; values made JSON-safe
The backend masks again for columns classified personal in the catalogue (CONTRACT section 6).
"""
from __future__ import annotations

import hashlib
import math
import re
from datetime import date, datetime, time, timezone
from decimal import Decimal
from typing import Any, Iterable

MAX_SAMPLE_ROWS = 20
MASK = "***"
PERSONAL_NAME = re.compile(
    r"(e_?mail|phone|mobile|birth|dob|address|street|postcode|first_?name|last_?name|surname|full_?name|"
    r"customer_name|person_name|passport|licen[cs]e|tfn|medicare|iban|account_number|card)",
    re.IGNORECASE,
)


def json_safe(value: Any) -> Any:
    if value is None:
        return None
    try:
        import pandas as pd  # noqa: PLC0415
        if value is pd.NaT:
            return None
        if isinstance(value, pd.Timestamp):
            return None if pd.isna(value) else json_safe(value.to_pydatetime())
    except ImportError:  # pragma: no cover
        pass
    if hasattr(value, "item") and not isinstance(value, (str, bytes)):  # numpy scalars
        try:
            value = value.item()
        except (ValueError, TypeError):
            pass
    if isinstance(value, float):
        return None if math.isnan(value) or math.isinf(value) else value
    if isinstance(value, Decimal):
        return float(value)
    if isinstance(value, datetime):
        if value.tzinfo is not None:
            value = value.astimezone(timezone.utc).replace(tzinfo=None)
        return value.isoformat() + "Z"
    if isinstance(value, (date, time)):
        return value.isoformat()
    if isinstance(value, bytes):
        return value.hex()
    if isinstance(value, (str, int, bool)):
        return value
    try:  # pandas NaT / NA
        import pandas as pd  # noqa: PLC0415
        if pd.isna(value):
            return None
    except (TypeError, ValueError):
        pass
    return str(value)


def hash_value(value: Any) -> str | None:
    if value is None:
        return None
    return "sha256:" + hashlib.sha256(str(value).encode("utf-8")).hexdigest()[:16]


def is_personal(column: str) -> bool:
    return bool(PERSONAL_NAME.search(column))


def mask_rows(rows: Iterable[dict], mask_columns: Iterable[str] = (), hash_columns: Iterable[str] = (),
              max_rows: int = MAX_SAMPLE_ROWS) -> list[dict]:
    masked_set = {c.lower() for c in mask_columns}
    hashed_set = {c.lower() for c in hash_columns}
    out: list[dict] = []
    for row in rows:
        if len(out) >= min(max_rows, MAX_SAMPLE_ROWS):
            break
        clean: dict[str, Any] = {}
        for col, value in row.items():
            col = str(col)
            value = json_safe(value)
            low = col.lower()
            if low in masked_set or is_personal(col):
                clean[col] = None if value is None else MASK
            elif low in hashed_set:
                clean[col] = hash_value(value)
            else:
                clean[col] = value
        out.append(clean)
    return out
