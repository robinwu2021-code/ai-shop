#!/usr/bin/env python3
"""Operate one store at its observed writer epoch, or switch a list of stores, using a private ops gateway."""
import argparse
import collections
import http.client
import json
import os
import re
import sys
import time
from urllib.parse import urlsplit

STORE = re.compile(r"[A-Za-z0-9_-]{1,64}")


class Gateway:
    def __init__(self, parser):
        self.url = urlsplit(os.environ["MALL_OPS_URL"])
        if self.url.scheme == "https":
            self.connection = http.client.HTTPSConnection
        elif self.url.scheme == "http" and self.url.hostname in {"localhost", "127.0.0.1", "::1"}:
            self.connection = http.client.HTTPConnection
        else:
            parser.error("Use HTTPS or a loopback tunnel")

    def send(self, store, action, **command):
        client = self.connection(self.url.hostname, self.url.port, timeout=30)
        try:
            client.request("POST", self.url.path.rstrip("/") + "/internal/platstore/providers/" + store,
                           json.dumps({"action": action, **command}).encode(), headers={
                               "Content-Type": "application/json",
                               "X-Mall-Operator": os.environ["MALL_OPERATOR"],
                               "X-Mall-Operator-Token": os.environ["MALL_OPERATOR_TOKEN"]})
            reply = client.getresponse()
            return reply.status, reply.read().decode()
        finally:
            client.close()

    def ask(self, store, action, **command):
        status, body = self.send(store, action, **command)
        if status // 100 != 2:
            raise RuntimeError(f"{action} {status} {body[:200]}")
        value = json.loads(body) if body else {}
        # The embedded mall answers with the value itself, platstore wraps it.
        return value["result"] if isinstance(value, dict) and set(value) == {"result"} else value


def switch(gateway, store, target, wait):
    """Safe to repeat: a switched store is skipped, a paused one continues."""
    owner = gateway.ask(store, "STATUS")
    if owner["provider"] == target and owner["state"] == "ACTIVE":
        return "already", ""
    epoch = owner["epoch"]
    gateway.ask(store, "PAUSE", expectedEpoch=epoch)
    if owner["provider"] == target:
        gateway.ask(store, "RESUME", expectedEpoch=epoch)
        return "resumed", ""
    until = time.monotonic() + wait
    while tickets := gateway.ask(store, "IN_FLIGHT", expectedEpoch=epoch):
        if time.monotonic() >= until:
            # Left paused on purpose: a ticket that never ends needs a person to check what it wrote.
            return "blocked", "unfinished " + ",".join(t["ticketNo"] for t in tickets)
        time.sleep(0.2)
    after = gateway.ask(store, "HANDOVER", expectedEpoch=epoch, target=target)
    if after["provider"] != target or after["state"] != "ACTIVE":
        return "failed", json.dumps(after)
    return "switched", ""


def switch_all(gateway, stores, target, wait):
    counts = collections.Counter()
    started = time.monotonic()
    for store in stores:
        try:
            outcome, detail = switch(gateway, store, target, wait)
        except (RuntimeError, OSError, http.client.HTTPException, ValueError, KeyError) as error:
            outcome, detail = "failed", str(error)
        counts[outcome] += 1
        if detail:
            print(store, outcome, detail, flush=True)
    print(f"{len(stores)} stores to {target} in {time.monotonic() - started:.1f}s: "
          + (", ".join(f"{name} {n}" for name, n in sorted(counts.items())) or "nothing to do"))
    return int(bool(counts["failed"] or counts["blocked"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("store", help="store number, or with switch-all a file of store numbers (- for stdin)")
    parser.add_argument("action", choices=["status", "pause", "in-flight", "handover", "resume", "reconcile",
                                           "switch-all"])
    parser.add_argument("--epoch", type=int)
    parser.add_argument("--target", choices=["embedded", "platstore"])
    parser.add_argument("--ticket")
    parser.add_argument("--reconciliation-ref")
    parser.add_argument("--wait", type=float, default=30, help="seconds to wait for unfinished work per store")
    args = parser.parse_args()
    if args.action in ("handover", "switch-all") and not args.target:
        parser.error("--target is required")
    if args.action == "switch-all":
        source = sys.stdin if args.store == "-" else open(args.store, encoding="utf-8")
        with source:
            stores = list(dict.fromkeys(line.strip() for line in source if line.strip()))
        if bad := [s for s in stores if not STORE.fullmatch(s)]:
            parser.error("Invalid store number: " + bad[0])
        return switch_all(Gateway(parser), stores, args.target.upper(), args.wait)
    if not STORE.fullmatch(args.store):
        parser.error("Invalid store number")
    if args.action != "status" and (args.epoch is None or args.epoch < 1):
        parser.error("--epoch is required")
    if args.action == "reconcile" and not (args.ticket and args.reconciliation_ref):
        parser.error("--ticket and --reconciliation-ref are required")
    status, body = Gateway(parser).send(
        args.store, args.action.replace("-", "_").upper(), expectedEpoch=args.epoch,
        target=args.target.upper() if args.target else None, ticketNo=args.ticket,
        reconciliationRef=args.reconciliation_ref)
    print(status, body)
    return int(status // 100 != 2)


if __name__ == "__main__":
    raise SystemExit(main())
