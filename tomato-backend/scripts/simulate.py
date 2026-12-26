import asyncio
import hashlib
import hmac
import json
import random
import time
import uuid
import httpx

BASE_URL = "http://localhost:8080"
WEBHOOK_SECRET = "whsec_aiopen_r2_test"
BASE_LAT, BASE_LNG = 12.9716, 77.5946


def sign_webhook(raw_body: str) -> str:
    ts = str(int(time.time()))
    sig = hmac.new(
        WEBHOOK_SECRET.encode(),
        f"{ts}.{raw_body}".encode(),
        hashlib.sha256,
    ).hexdigest()
    return f"t={ts},v1={sig}"


async def rider_loop(client: httpx.AsyncClient, rider: dict, stop_event: asyncio.Event, stats: dict):
    lat = BASE_LAT + random.uniform(-0.01, 0.01)
    lng = BASE_LNG + random.uniform(-0.01, 0.01)
    headers = {"Authorization": f"Bearer {rider['token']}"}

    while not stop_event.is_set():
        # Move slightly every 5 seconds
        lat += random.uniform(-0.0005, 0.0005)
        lng += random.uniform(-0.0005, 0.0005)

        try:
            await client.post(
                f"{BASE_URL}/api/riders/{rider['id']}/location",
                json={"lat": lat, "lng": lng},
                headers=headers,
            )
            res = await client.get(f"{BASE_URL}/api/riders/{rider['id']}/offers", headers=headers)
            if res.status_code == 200:
                for offer in res.json().get("offers", []):
                    acc = await client.post(
                        f"{BASE_URL}/api/riders/{rider['id']}/offers/{offer['offer_id']}/accept",
                        headers=headers,
                    )
                    if acc.status_code == 200:
                        stats["accepted"] += 1
        except Exception:
            pass

        await asyncio.sleep(5)


async def create_and_ready_order(client: httpx.AsyncClient, customer: dict, restaurant: dict, stats: dict):
    cust_headers = {
        "Authorization": f"Bearer {customer['token']}",
        "Idempotency-Key": str(uuid.uuid4()),
    }
    rest_headers = {"Authorization": f"Bearer {restaurant['token']}"}

    # 1. Place order
    order_res = await client.post(
        f"{BASE_URL}/api/orders",
        json={
            "restaurantId": restaurant["id"],
            "total": round(random.uniform(150.0, 650.0), 2),
            "restaurantLat": BASE_LAT + random.uniform(-0.005, 0.005),
            "restaurantLng": BASE_LNG + random.uniform(-0.005, 0.005),
            "customerLat": BASE_LAT + random.uniform(-0.01, 0.01),
            "customerLng": BASE_LNG + random.uniform(-0.01, 0.01),
        },
        headers=cust_headers,
    )
    if order_res.status_code != 201:
        return
    order_id = order_res.json()["id"]
    stats["created"] += 1

    # 2. Send signed payment.succeeded webhook
    payload = json.dumps({
        "id": f"evt_{uuid.uuid4().hex}",
        "type": "payment.succeeded",
        "data": {"order_id": order_id, "amount": 250.00},
    })
    await client.post(
        f"{BASE_URL}/api/payments/webhook",
        content=payload,
        headers={"Content-Type": "application/json", "X-Signature": sign_webhook(payload)},
    )

    # 3. Mark order READY (triggers async Redis Stream dispatch)
    ready_res = await client.post(
        f"{BASE_URL}/api/orders/{order_id}/status",
        json={"status": "READY"},
        headers=rest_headers,
    )
    if ready_res.status_code == 200:
        stats["ready"] += 1


async def main():
    stats = {"created": 0, "ready": 0, "accepted": 0}
    stop_event = asyncio.Event()

    async with httpx.AsyncClient(timeout=15.0) as client:
        print("Seeding 100 riders, 10 restaurants, 50 customers...")
        seed_res = await client.post(
            f"{BASE_URL}/api/eval/actors",
            json={
                "riders": 100,
                "restaurants": 10,
                "customers": 50,
                "near": {"lat": BASE_LAT, "lng": BASE_LNG},
                "rider_capacity": 2,
            },
        )
        seed_res.raise_for_status()
        actors = seed_res.json()

        # Start 100 moving riders in background
        rider_tasks = [
            asyncio.create_task(rider_loop(client, r, stop_event, stats))
            for r in actors["riders"]
        ]

        # Fire 200 orders in batches of 20
        print("Creating 200 orders (PLACED -> PAID -> READY)...")
        for _ in range(0, 200, 20):
            batch = [
                create_and_ready_order(
                    client,
                    random.choice(actors["customers"]),  # NOSONAR - non-security simulator data
                    random.choice(actors["restaurants"]),  # NOSONAR - non-security simulator data
                    stats,
                )
                for _ in range(20)
            ]
            await asyncio.gather(*batch)
        print("Waiting 15s for async dispatch & rider acceptance...")
        await asyncio.sleep(15)
        stop_event.set()
        await asyncio.gather(*rider_tasks, return_exceptions=True)

    print(f"Simulation complete -> Created: {stats['created']}, Ready: {stats['ready']}, Accepted: {stats['accepted']}")


if __name__ == "__main__":
    asyncio.run(main())