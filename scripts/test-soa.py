"""Kiểm thử trực tiếp bản SOA demo. Tạo đơn và lưu kết quả để xem trong pgAdmin."""
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
import json
from time import monotonic, sleep
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4

ROOT = "http://127.0.0.1:8182/api"
token = None


def call(path, body=None, key=None, expected=200, auth=None):
    headers = {"Content-Type": "application/json"}
    if token or auth:
        headers["Authorization"] = "Bearer " + (auth or token)
    if key:
        headers["Idempotency-Key"] = key
    data = None if body is None else json.dumps(body).encode()
    try:
        response = urlopen(Request(ROOT + path, data, headers), timeout=20)
    except HTTPError as error:
        response = error
    with response:
        result = json.load(response)
        if expected == "race":
            return response.status, result.get("data")
        if response.status != expected:
            raise AssertionError((path, response.status, result.get("message")))
        return result.get("data")


def run():
    global token
    for port in [8181, 8182, 8183]:
        with urlopen(f"http://127.0.0.1:{port}/actuator/health", timeout=5) as health:
            assert json.load(health)["status"] == "UP"
    second = call("/v1/auth/login", {"email": "customer2@smashcourt.vn", "password": "123456"})["accessToken"]
    token = call("/v1/auth/login", {"email": "customer@smashcourt.vn", "password": "123456"})["accessToken"]
    day = date.today() + timedelta(days=3)
    for _ in range(60):
        slots = call(f"/courts/3/availability?date={day}")["slots"]
        free = [slot for slot in slots if slot["available"]]
        if len(free) >= 7:
            break
        day += timedelta(days=1)
    assert len(free) >= 7
    for slot, scenario in zip(free, ["SUCCESS", "FAILED", "DELAYED_SUCCESS", "CANCEL", "RACE", "BACKGROUND", "CANCEL_LATE"]):
        check = dict(courtId=3, date=str(day), startTime=slot["startTime"], endTime=slot["endTime"])
        assert call("/courts/check-availability", check)["isAvailable"]
        check["bookingDate"] = check.pop("date")
        if scenario == "RACE":
            def compete(jwt):
                return call("/bookings", check, uuid4().hex, "race", auth=jwt)
            with ThreadPoolExecutor(2) as pool:
                race = list(pool.map(compete, (token, second)))
            print("Hai khách", [r[0] for r in race])
            assert sorted(r[0] for r in race) == [201, 409]
            winner = next(i for i in range(2) if race[i][0] == 201)
            call("/bookings/" + str(race[winner][1]["id"]) + "/cancel", {}, auth=(token, second)[winner])
            continue
        key = uuid4().hex
        def hold():
            return call("/bookings", check, key, 201)["id"]
        with ThreadPoolExecutor(2) as pool:
            ids = list(pool.map(lambda _: hold(), range(2)))
        assert ids[0] == ids[1]
        booking = ids[0]
        path = f"/bookings/{booking}"
        call("/bookings", check, uuid4().hex, 409)
        checkout = call(path + "/checkout", {"paymentMethod": "MOCK"})
        if scenario == "CANCEL":
            assert call(path + "/cancel", {})["status"] == "CANCELLED"
            assert call(path + "/cancel", {})["status"] == "CANCELLED"
            print(booking, scenario, "OK")
            continue
        payload = {"bookingId": booking, "orderCode": checkout["orderCode"]}
        start = monotonic()
        action = "DELAYED_SUCCESS" if scenario in ("BACKGROUND", "CANCEL_LATE") else scenario
        first = call("/payments/simulate?scenario=" + action, payload)
        print(booking, scenario, first["status"], round(monotonic() - start, 2), "s", flush=True)
        if scenario == "DELAYED_SUCCESS":
            assert first["status"] == "PENDING_PAYMENT"
        if scenario == "CANCEL_LATE":
            call(path + "/cancel", {}, expected=409)
        if scenario == "BACKGROUND":
            sleep(12)
            assert call(path)["status"] == "CONFIRMED"
        payment = call(f"/payments/booking/{booking}")
        assert payment["providerOrderCode"] == checkout["orderCode"]
        if scenario == "FAILED":
            assert payment["status"] == "FAILED"
            assert call(path + "/cancel", {})["status"] == "CANCELLED"
        else:
            assert payment["status"] == "SUCCESS"
            assert call(path)["status"] == "CONFIRMED"
            call("/payments/mock-success", payload)
            assert call(f"/payments/booking/{booking}")["id"] == payment["id"]
    print("OK")


if __name__ == "__main__":
    run()
