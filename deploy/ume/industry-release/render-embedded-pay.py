#!/usr/bin/env python3
"""Generate the one-time copy SQL for Shop's embedded payment and settlement tables."""

import argparse
import re
from pathlib import Path


# The other tables were empty when the legacy ownership was verified.
TABLES_WITH_DATA = (
    "pay_api_request_log",
    "pay_channel_lifecycle_log",
    "pay_onboarding",
    "pay_onboarding_version",
    "pay_platform_collection_head",
    "pay_platform_collection_profile",
    "stl_payment",
    "sys_market",
)


def identifier(value):
    if not re.fullmatch(r"[a-z][a-z0-9_]{0,63}", value):
        raise argparse.ArgumentTypeError("expected a lowercase MySQL identifier")
    return value


def render(source, target, tables):
    table_names = ", ".join(f"'{table}'" for table in tables)
    empty = sorted(set(tables) - set(TABLES_WITH_DATA))
    print(f"""-- Run with Shop payment writers paused, against a verified backup. Do not use --force.
-- Preserve pending requests and audit records as-is. NearPay keeps its own database and API.
USE `{source}`;
CREATE TEMPORARY TABLE embedded_pay_assertion (
    passed TINYINT NOT NULL CHECK (passed = 1)
) ENGINE = InnoDB;

INSERT INTO embedded_pay_assertion
SELECT COUNT(*) = {len(tables)} FROM information_schema.tables
WHERE table_schema = '{source}' AND engine = 'InnoDB'
    AND table_name IN ({table_names});

INSERT INTO embedded_pay_assertion
SELECT NOT EXISTS (
    SELECT 1 FROM information_schema.triggers
    WHERE event_object_schema = '{source}' AND event_object_table IN ({table_names})
) AND NOT EXISTS (
    SELECT 1 FROM information_schema.referential_constraints
    WHERE constraint_schema = '{source}' AND table_name IN ({table_names})
);""")
    print("INSERT INTO embedded_pay_assertion\nSELECT "
          + "\n   AND ".join(f"NOT EXISTS (SELECT 1 FROM `{source}`.`{table}`)" for table in empty) + ";")
    print(f"\nCREATE DATABASE `{target}` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;")
    for table in tables:
        print(f"CREATE TABLE `{target}`.`{table}` LIKE `{source}`.`{table}`;")
    print("\nSTART TRANSACTION WITH CONSISTENT SNAPSHOT;")
    for table in TABLES_WITH_DATA:
        print(f"INSERT INTO `{target}`.`{table}` SELECT * FROM `{source}`.`{table}`;")
    print("INSERT INTO embedded_pay_assertion\nSELECT "
          + "\n   AND ".join(
              f"(SELECT COUNT(*) FROM `{target}`.`{table}`) = (SELECT COUNT(*) FROM `{source}`.`{table}`)"
              for table in TABLES_WITH_DATA
          ) + ";")
    print("COMMIT;")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=identifier, default="ai_shop_ume")
    parser.add_argument("--target", type=identifier, required=True)
    args = parser.parse_args()
    if args.source == args.target:
        parser.error("source and target must differ")
    tables = Path(__file__).with_name("embedded-pay-tables.txt").read_text(encoding="utf-8").splitlines()
    if not tables or sorted(set(tables)) != tables or not set(TABLES_WITH_DATA) <= set(tables):
        parser.error("invalid payment table inventory")
    render(args.source, args.target, [identifier(table) for table in tables])


if __name__ == "__main__":
    main()
