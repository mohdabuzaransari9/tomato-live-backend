#!/usr/bin/env python3
"""Load simulator for Tomato Live.

Creates actors through the eval hook, then drives orders end to end:
create -> payment webhook -> ACCEPTED -> READY -> offer -> accept ->
PICKED_UP -> DELIVERED, keeping rider locations fresh while moving.

Usage:
    python3 scripts/simulate.py --base-url https://your-live-link \\
        --orders 200 --riders 100 --restaurants 10 --customers 10

The server must have ENABLE_EVAL_ACTORS=true.
Payment webhook secret comes from PAYMENT_WEBHOOK_SECRET
(defaults to the test secret from the challenge brief).
"""

import argparse
import hashlib
import hmac
import json
import os
import random
import time
import urllib.error
import urllib.request


def call(base, method, path, body=None, token=None, headers=None, raw=None):
    data = raw
    if body is not None:
        data = json.dumps(body).encode()
    req = urllib.request.Request(base + path, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    for key, value in (headers or {}).items():
        req.add_header(key, value)
    try:
        with urllib.request.urlopen(req, timeout=30) as res:
            text = res.read().decode()
            return res.status, (json.loads(text) if text else {})
    except urllib.error.HTTPError as err:
        text = err.read().decode()
        try:
            payload = json.loads(text)
        except json.JSONDecodeError:
            payload = {"raw": text}
        return err.code, payload


def sign(secret, timestamp, raw_body):
    signed = f"{timestamp}.{raw_body}".encode()
    digest = hmac.new(secret.encode(), signed, hashlib.sha256).hexdigest()
    return f"t={timestamp},v1={digest}"


def ping_all_riders(base, riders, lat, lng):
    for rider in riders:
        call(base, "POST", f"/api/riders/{rider['id']}/location",
             {"lat": lat, "lng": lng}, token=rider["token"])


def wait_for_offer(base, riders, order_id, timeout_seconds=45):
    deadline = time.time() + timeout_seconds
    while time.time() < deadline:
        for rider in riders:
            status, payload = call(base, "GET", f"/api/riders/{rider['id']}/offers",
                                   token=rider["token"])
            if status != 200:
                continue
            for offer in payload.get("offers", []):
                if offer.get("order_id") == order_id:
                    return rider, offer["offer_id"]
        time.sleep(1)
    return None, None


def main():
    parser = argparse.ArgumentParser(description="Tomato Live load simulator")
    parser.add_argument("--base-url", default=os.environ.get("BASE_URL", "http://localhost:8080"))
    parser.add_argument("--orders", type=int, default=200)
    parser.add_argument("--riders", type=int, default=100)
    parser.add_argument("--restaurants", type=int, default=10)
    parser.add_argument("--customers", type=int, default=10)
    parser.add_argument("--rider-capacity", type=int, default=2)
    parser.add_argument("--near-lat", type=float, default=28.61)
    parser.add_argument("--near-lng", type=float, default=77.20)
    parser.add_argument("--webhook-secret",
                        default=os.environ.get("PAYMENT_WEBHOOK_SECRET", "whsec_aiopen_r2_test"))
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    rng = random.Random(args.seed)
    started = time.time()

    status, actors = call(base, "POST", "/api/eval/actors", {
        "riders": args.riders,
        "restaurants": args.restaurants,
        "customers": args.customers,
        "near": {"lat": args.near_lat, "lng": args.near_lng},
        "rider_capacity": args.rider_capacity,
    })
    if status != 200:
        raise SystemExit(f"eval actors failed: HTTP {status} {actors} "
                         "(is ENABLE_EVAL_ACTORS=true on the server?)")
    riders = actors["riders"]
    restaurants = actors["restaurants"]
    customers = actors["customers"]
    print(f"actors: {len(riders)} riders, {len(restaurants)} restaurants, {len(customers)} customers")

    ping_all_riders(base, riders, args.near_lat, args.near_lng)

    delivered = 0
    for i in range(args.orders):
        customer = customers[i % len(customers)]
        restaurant = restaurants[i % len(restaurants)]
        delivery_lat = args.near_lat + rng.uniform(-0.02, 0.02)
        delivery_lng = args.near_lng + rng.uniform(-0.02, 0.02)

        status, order = call(base, "POST", "/api/orders", {
            "restaurant_id": restaurant["id"],
            "items": [{"name": "Burger", "quantity": 1, "price": 250}],
            "delivery_lat": delivery_lat,
            "delivery_lng": delivery_lng,
        }, token=customer["token"], headers={"Idempotency-Key": f"sim-{args.seed}-{i}"})
        if status not in (200, 201):
            raise SystemExit(f"order {i} create failed: HTTP {status} {order}")
        order_id = order["id"]
        total = order.get("total", 250)

        raw_body = json.dumps({
            "id": f"sim-evt-{args.seed}-{i}",
            "type": "payment.succeeded",
            "data": {"order_id": order_id, "amount": total},
        })
        timestamp = str(int(time.time()))
        status, _ = call(base, "POST", "/api/payments/webhook", raw=raw_body.encode(),
                         headers={"X-Signature": sign(args.webhook_secret, timestamp, raw_body)})
        if status != 200:
            raise SystemExit(f"order {order_id} webhook failed: HTTP {status}")

        for target in ("ACCEPTED", "READY"):
            status, _ = call(base, "POST", f"/api/orders/{order_id}/status",
                             {"status": target}, token=restaurant["token"])
            if status != 200:
                raise SystemExit(f"order {order_id} {target} failed: HTTP {status}")

        rider, offer_id = wait_for_offer(base, riders, order_id)
        if rider is None:
            ping_all_riders(base, riders, args.near_lat, args.near_lng)
            rider, offer_id = wait_for_offer(base, riders, order_id, timeout_seconds=30)
        if rider is None:
            raise SystemExit(f"order {order_id} got no offer within timeout")

        status, _ = call(base, "POST", f"/api/riders/{rider['id']}/offers/{offer_id}/accept",
                         {}, token=rider["token"])
        if status != 200:
            raise SystemExit(f"order {order_id} accept failed: HTTP {status}")

        status, _ = call(base, "POST", f"/api/orders/{order_id}/status",
                         {"status": "PICKED_UP"}, token=rider["token"])
        if status != 200:
            raise SystemExit(f"order {order_id} pickup failed: HTTP {status}")

        call(base, "POST", f"/api/riders/{rider['id']}/location",
             {"lat": delivery_lat, "lng": delivery_lng}, token=rider["token"])
        status, _ = call(base, "POST", f"/api/orders/{order_id}/status",
                         {"status": "DELIVERED"}, token=rider["token"])
        if status != 200:
            raise SystemExit(f"order {order_id} delivery failed: HTTP {status}")

        delivered += 1
        if delivered % 10 == 0 or delivered == args.orders:
            print(f"delivered {delivered}/{args.orders} in {time.time() - started:.1f}s")

    print(f"done: {delivered} orders delivered in {time.time() - started:.1f}s")


if __name__ == "__main__":
    main()
