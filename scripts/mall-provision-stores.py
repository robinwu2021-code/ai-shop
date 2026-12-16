#!/usr/bin/env python3
"""Open the free plan in platstore for stores created while it was down.

Reads "store entity businessType" lines from stdin. Safe to repeat: an opened store is left unchanged.
Before a rollback the new package does this itself; use this only when the embedded mall is already back.
"""
import base64
import hashlib
import hmac
import http.client
import json
import os
import sys
import time
from urllib.parse import urlencode, urlsplit


def provision(url, key, store, entity, business_type, currency):
    path = f"/internal/platform-mall/v1/stores/{store}/provision"
    body = json.dumps({"businessTypeCode": business_type, "currency": currency}).encode()
    context = base64.urlsafe_b64encode(urlencode({
        "op": "ai-shop", "realm": "SERVICE", "mch": entity, "store": store, "points": "platstore:store:provision",
        "rid": f"provision-{store}", "ts": int(time.time() * 1000), "method": "POST", "path": path,
        "body": hashlib.sha256(body).hexdigest()}).encode()).rstrip(b"=")
    client = http.client.HTTPConnection(url.hostname, url.port, timeout=30)
    try:
        client.request("POST", path, body, {
            "Content-Type": "application/json", "X-Gateway-Context": context.decode(),
            "X-Gateway-Signature": hmac.new(key.encode(), context, hashlib.sha256).hexdigest()})
        reply = client.getresponse()
        return reply.status, reply.read().decode()
    finally:
        client.close()


def main():
    url = urlsplit(os.environ["MALL_PLATSTORE_URL"])
    if url.scheme != "http" or url.hostname not in {"localhost", "127.0.0.1", "::1"}:
        raise SystemExit("Use a loopback address or tunnel")
    key = os.environ["MALL_GATEWAY_SIGNING_KEY"]
    currency = os.environ.get("MALL_CURRENCY", "TWD")
    failed = 0
    for line in sys.stdin:
        if line.strip():
            store, entity, business_type = line.split()
            status, body = provision(url, key, store, entity, business_type, currency)
            failed += status != 200
            print(store, status, body)
    return int(bool(failed))


if __name__ == "__main__":
    raise SystemExit(main())
