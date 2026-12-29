"""Generate the synthetic file sources of the monitored estate (local stand-in for ADLS landing files).

    python estate/files/generate_files.py <target_dir> [--force]

Writes (deterministic, seed 42, all values synthetic):
    vendor/vendor_files.csv       bronze.vendor_files  - vendor master file drops (600 rows, 3 with no vendor_id)
    vendor/vendor_files.parquet   same rows as Parquet (only when pandas + pyarrow are installed)

The quality-engine container calls this at start when ESTATE_FILES is empty. Existing files are kept unless --force.
Standard library only for the CSV, so it also runs in CI without extra packages.
"""
from __future__ import annotations

import csv
import os
import random
import sys
from datetime import datetime, timedelta, timezone

VENDOR_FILE_COLUMNS = ["file_name", "row_no", "vendor_id", "vendor_name", "bank_country", "bank_bsb", "received_at"]
BANK_COUNTRIES = ["AU", "AU", "AU", "AU", "NZ", "SG", "GB"]


def vendor_file_rows(n: int = 600, seed: int = 42) -> list[dict]:
    rng = random.Random(seed)
    base = datetime(2026, 12, 1, tzinfo=timezone.utc)
    rows = []
    for i in range(1, n + 1):
        file_no = (i - 1) // 100 + 1
        rows.append({
            "file_name": f"vendor_master_{file_no:03d}.csv",
            "row_no": (i - 1) % 100 + 1,
            # 3 rows arrive without a vendor id (MEDIUM completeness failure on bronze.vendor_files)
            "vendor_id": "" if i in (77, 311, 545) else f"V{10000 + rng.randint(1, 1186)}",
            "vendor_name": f"Vendor {i}",
            "bank_country": rng.choice(BANK_COUNTRIES),
            "bank_bsb": f"{rng.randint(0, 999999):06d}",
            "received_at": (base + timedelta(hours=file_no * 4)).strftime("%Y-%m-%dT%H:%M:%SZ"),
        })
    return rows


def write_csv(path: str, rows: list[dict]) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=VENDOR_FILE_COLUMNS)
        writer.writeheader()
        writer.writerows(rows)


def write_parquet(path: str, rows: list[dict]) -> bool:
    try:
        import pandas as pd  # noqa: PLC0415
    except ImportError:
        return False
    df = pd.DataFrame(rows, columns=VENDOR_FILE_COLUMNS)
    df["vendor_id"] = df["vendor_id"].replace("", None)
    try:
        df.to_parquet(path, index=False)
    except ImportError:  # no pyarrow / fastparquet
        return False
    return True


def generate(target: str, force: bool = False) -> list[str]:
    written = []
    rows = vendor_file_rows()
    csv_path = os.path.join(target, "vendor", "vendor_files.csv")
    if force or not os.path.exists(csv_path):
        write_csv(csv_path, rows)
        written.append(csv_path)
    pq_path = os.path.join(target, "vendor", "vendor_files.parquet")
    if (force or not os.path.exists(pq_path)) and write_parquet(pq_path, rows):
        written.append(pq_path)
    return written


def main(argv: list[str]) -> int:
    if not argv:
        print(__doc__)
        return 2
    for path in generate(argv[0], force="--force" in argv[1:]):
        print(f"wrote {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
