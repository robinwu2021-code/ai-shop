#!/usr/bin/env python3
"""Operate one store at its observed writer epoch using a private ops gateway."""
import argparse
import http.client
import json
import os
import re
from urllib.parse import urlsplit


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("store")
    parser.add_argument("action", choices=["status", "pause", "in-flight", "handover", "resume", "reconcile"])
    parser.add_argument("--epoch", type=int)
    parser.add_argument("--target", choices=["embedded", "platstore"])
    parser.add_argument("--ticket")
    parser.add_argument("--reconciliation-ref")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", args.store):
        parser.error("Invalid store number")
    if args.action != "status" and (args.epoch is None or args.epoch < 1):
        parser.error("--epoch is required")
    if args.action == "handover" and not args.target:
        parser.error("--target is required")
    if args.action == "reconcile" and not (args.ticket and args.reconciliation_ref):
        parser.error("--ticket and --reconciliation-ref are required")
    url = urlsplit(os.environ["MALL_OPS_URL"])
    if url.scheme == "https":
        connection = http.client.HTTPSConnection
    elif url.scheme == "http" and url.hostname in {"localhost", "127.0.0.1", "::1"}:
        connection = http.client.HTTPConnection
    else:
        parser.error("Use HTTPS or a loopback tunnel")
    body = {"action": args.action.replace("-", "_").upper(), "expectedEpoch": args.epoch,
            "target": args.target.upper() if args.target else None, "ticketNo": args.ticket,
            "reconciliationRef": args.reconciliation_ref}
    client = connection(url.hostname, url.port, timeout=30)
    try:
        client.request("POST", url.path.rstrip("/") + "/internal/platstore/providers/" + args.store,
                       json.dumps(body).encode(), headers={"Content-Type": "application/json",
                       "X-Mall-Operator": os.environ["MALL_OPERATOR"],
                       "X-Mall-Operator-Token": os.environ["MALL_OPERATOR_TOKEN"]})
        reply = client.getresponse()
        print(reply.status, reply.read().decode())
        return int(reply.status // 100 != 2)
    finally:
        client.close()


if __name__ == "__main__":
    raise SystemExit(main())
