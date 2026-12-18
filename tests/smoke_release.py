"""NadiOrbit release checks on synthetic data; invoke using release_stage.sh only."""
import base64
import concurrent.futures
import hashlib
import hmac
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import sys
import time
from datetime import datetime, time as day_time, timedelta
from http.cookies import SimpleCookie
from zoneinfo import ZoneInfo

URL = os.environ["GYM_TEST_URL"]
match = re.fullmatch(r"http://127\.0\.0\.1:([1-9][0-9]{3,4})", URL)
assert match, "Release smoke permits an isolated loopback application only."
PORT = int(match.group(1))
ops_match = re.fullmatch(r"http://127\.0\.0\.1:([1-9][0-9]{3,4})", os.environ.get("GYM_TEST_OPS_URL", URL))
assert ops_match, "Operator rehearsal must also be isolated loopback."
OPS_PORT = int(ops_match.group(1))
PUBLIC = os.environ["GYM_PUBLIC_HOST"]
OPERATOR = os.environ["GYM_OPERATOR_HOST"]
assert PUBLIC == "public.orbit.example.test" and OPERATOR == "ops.orbit.example.test"
BASELINE_OWNER = "DisposableOwner!2026"
OWNER = secrets.token_urlsafe(24)
MEMBER = secrets.token_urlsafe(24)
MEMBER_NEW = secrets.token_urlsafe(24)
SESSION = "__Host-NadiOrbitSession"


class Client:
    def __init__(self, host=PUBLIC):
        self.host = host
        self.cookies = {}

    def fork(self):
        kid = Client(self.host)
        kid.cookies = self.cookies.copy()
        return kid

    def call(self, path, *, method="GET", body=None, expected=200):
        assert path.startswith("/api/"), "This helper is for relative API paths."
        write = method not in ("GET", "HEAD")
        if write and "XSRF-TOKEN" not in self.cookies:
            self.call("/api/auth/csrf")
        headers = {"Host": self.host, "Accept": "application/json"}
        if self.cookies:
            headers["Cookie"] = "; ".join(f"{k}={v}" for k, v in self.cookies.items())
        if write:
            headers["X-XSRF-TOKEN"] = self.cookies["XSRF-TOKEN"]
        wire = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            wire = json.dumps(body, ensure_ascii=True).encode("utf-8")
        conn = http.client.HTTPConnection("127.0.0.1", OPS_PORT if self.host == OPERATOR else PORT, timeout=12)
        try:
            conn.request(method, path, body=wire, headers=headers)
            response = conn.getresponse()
            status, raw = response.status, response.read()
            for key, value in response.getheaders():
                if key.lower() == "set-cookie":
                    batch = SimpleCookie()
                    batch.load(value)
                    for name, cookie in batch.items():
                        if not cookie.value or cookie["max-age"] == "0":
                            self.cookies.pop(name, None)
                        else:
                            self.cookies[name] = cookie.value
            output = json.loads(raw) if raw and "json" in (response.getheader("Content-Type") or "") else None
        finally:
            conn.close()
        options = expected if isinstance(expected, tuple) else (expected,)
        code = output.get("code") if isinstance(output, dict) else None
        # Never echo response content: login data, QR payloads and recovery tokens are private even in a test.
        assert status in options, f"{method} {path.split('?')[0]}: expected {options}, got {status} ({code})"
        return output

    def post(self, path, body=None, expected=200):
        return self.call(path, method="POST", body={} if body is None else body, expected=expected)

    def put(self, path, body, expected=200):
        return self.call(path, method="PUT", body=body, expected=expected)


def totp():
    secret = os.environ["GYM_PLATFORM_ADMIN_TOTP_SECRET"]
    key = base64.b32decode(secret + "=" * (-len(secret) % 8))
    digest = hmac.new(key, (int(time.time()) // 30).to_bytes(8, "big"), hashlib.sha1).digest()
    off = digest[-1] & 15
    number = (int.from_bytes(digest[off:off+4], "big") & 0x7fffffff) % 1000000
    return f"{number:06d}"


def owner_session(slug, name, password=OWNER):
    c = Client()
    c.post("/api/auth/login", {
        "gymSlug": slug, "username": name, "password": password,
    })
    assert SESSION in c.cookies
    return c


def restored_baseline_fixture():
    staff = owner_session("prod-smoke", "stage_owner", BASELINE_OWNER)
    members = staff.call("/api/members")
    assert [m["name"] for m in members] == ["Final QA Import"], "Restored fixture changed."
    assert staff.call("/api/payments") == [], "Restore should not synthesize any payments."
    print("PASS: restored production profile allows owner login and serves original isolated fixture.")


def release_scenarios():
    ops = Client(OPERATOR)
    assert ops.call("/api/platform/operator-entry")["mfaRequired"]
    ops.post("/api/platform/auth/login", {
        "username": os.environ["GYM_PLATFORM_ADMIN_USERNAME"],
        "password": os.environ["GYM_PLATFORM_ADMIN_PASSWORD"],
        "totp": totp(),
    })
    ops.call("/api/members", expected=404)
    Client().call("/api/platform/admin/gyms", expected=404)

    left, right = "qa-left", "qa-right"
    for slug in (left, right):
        ops.post("/api/platform/admin/gyms", {
            "gymSlug": slug, "gymName": f"Release QA {slug}", "username": "qa_owner",
            "displayName": "Staging Owner", "password": OWNER,
        }, expected=201)
    staged_plan = next(p for p in ops.call("/api/platform/admin/plans") if p["nameEn"] == "Staging check")
    staged_charge = {"gymSlug": right, "planId": staged_plan["id"], "period": "MONTHLY",
                     "method": "CASH", "reference": "QA ledger", "requestId": "qa-release-cash"}
    once = ops.post("/api/platform/admin/payments/manual", staged_charge)
    replay = ops.post("/api/platform/admin/payments/manual", staged_charge)
    assert once["id"] == replay["id"]
    assert sum(p["id"] == once["id"] for p in ops.call("/api/platform/admin/payments")) == 1
    print("PASS: repeating one manual SaaS payment request does not double record or activate it.")
    a, b = (owner_session(slug, "qa_owner") for slug in (left, right))
    a.post("/api/staff", {
        "username": "qa_reception", "displayName": "QA Reception", "role": "RECEPTION", "password": OWNER,
    }, expected=201)
    reception = owner_session(left, "qa_reception")
    signup = Client()
    left_path = f"/api/member/gyms/{left}"
    member_public = signup.call(left_path)
    assert member_public["passwordEnrollment"] is True
    assert member_public["smsAvailable"] is False

    # Staff owns the historical membership; a public request cannot claim it without review.
    phone = "01000004567"
    legacy = a.post("/api/members", {
        "name": "Existing QA Member", "phone": phone, "notes": "",
    }, expected=201)
    other = b.post("/api/members", {
        "name": "Second-gym QA Member", "phone": phone, "notes": "",
    }, expected=201)
    assert legacy["id"] != other["id"]
    received = signup.post(left_path + "/auth/register", {
        "name": "QA Applicant", "phone": phone, "password": MEMBER,
    }, expected=202)
    assert received["status"] == "SUBMITTED" and received.get("reviewCode"), "Missing private handoff code"
    assert "memberId" not in received and SESSION not in signup.cookies, "Registration granted premature access"
    trial = signup.post(left_path + "/auth/login", {"phone": phone, "password": MEMBER},
                        expected=(200, 401, 403, 409))
    if trial and "memberId" in trial:
        assert trial["memberId"] is None, "Pending account exposed a linked member"
    signup.call("/api/member/memberships", expected=(401, 403, 409))
    links = a.call("/api/member-staff/links")
    link = [v for v in links if v["phone"].replace("+20", "0") == phone][0]
    assert not any(v["id"] == link["id"] for v in b.call("/api/member-staff/links"))
    approved = reception.post(f"/api/member-staff/links/{link['id']}/approve",
                            {"reviewCode": received["reviewCode"]})
    assert approved["memberId"] == legacy["id"], "Approval duplicated the historical member"
    assert len(a.call("/api/members")) == 1 and len(b.call("/api/members")) == 1
    who = signup.post(left_path + "/auth/login", {"phone": phone, "password": MEMBER})
    assert who["memberId"] == legacy["id"]
    assert not signup.call("/api/member/memberships")
    print("PASS: no-SMS enrollment, staff-reviewed historical link, two-tenant roster isolation.")

    # Recovery must be a scoped one-time handoff. Old browser sessions are no longer authoritative.
    grant = reception.post(f"/api/member-staff/accounts/{legacy['id']}/recovery", expected=(200, 201))
    assert grant["expiresInSeconds"] > 0 and len(grant["token"]) >= 32
    recovered = Client()
    recovered.post(left_path + "/auth/recover", {"token": grant["token"], "password": MEMBER_NEW},
                   expected=204)
    signup.call("/api/member/auth/me", expected=(401, 403))
    recovered.post(left_path + "/auth/recover", {"token": grant["token"], "password": MEMBER_NEW},
                   expected=(400, 401, 403, 404, 409))
    recovered.post(left_path + "/auth/login", {"phone": phone, "password": MEMBER_NEW})
    print("PASS: one-time recovery through staff approval and old session revocation.")

    today = datetime.now(ZoneInfo("Africa/Cairo")).date()
    plan = a.post("/api/plans", {"name": "Short QA Plan", "durationDays": 4, "price": 100,
                                "active": True}, expected=201)
    start = today.isoformat()
    subscription = a.post("/api/memberships", {"memberId": legacy["id"], "planId": plan["id"],
                                              "startDate": start}, expected=201)
    a.post("/api/payments", {"membershipId": subscription["id"], "amount": 100, "method": "CASH"},
           expected=201)
    assert any(m["id"] == subscription["id"] for m in recovered.call("/api/member/memberships"))
    a.put("/api/renewals/settings", {"enabled": True, "daysBefore": 5, "notifyOnExpiry": True})
    assert recovered.call("/api/member/notifications/preferences")["renewalOptIn"] is False
    recovered.put("/api/member/notifications/preferences", {"renewalOptIn": True})
    first_notices = recovered.post("/api/member/notifications/refresh")
    second_notices = recovered.post("/api/member/notifications/refresh")
    assert len(first_notices) == len(second_notices) == 1
    # PostgreSQL rounds timestamp precision at persistence; compare stable event identity.
    assert first_notices[0]["id"] == second_notices[0]["id"]
    assert first_notices[0]["endDate"] == second_notices[0]["endDate"]
    assert first_notices[0]["kind"] == second_notices[0]["kind"] == "BEFORE_EXPIRY"
    assert not b.call("/api/renewals")["items"]
    print("PASS: opted-in reminders arrive through the in-app inbox and are not duplicated.")

    assert a.call("/api/gym-settings")["bookingsEnabled"] is True
    class_data = {"name": "QA Booked Class", "trainer": "Fixture Coach", "capacity": 5}
    end = datetime.fromisoformat(subscription["endDate"]).date()
    in_time = datetime.combine(today + timedelta(days=1), day_time(12)).isoformat()
    out_time = datetime.combine(end + timedelta(days=1), day_time(12)).isoformat()
    can_book = a.post("/api/classes", dict(class_data, startsAt=in_time), expected=201)
    cannot_book = a.post("/api/classes", dict(class_data, startsAt=out_time), expected=201)
    first_booking = recovered.post(f"/api/member/classes/{can_book['id']}/bookings", expected=(200, 201))
    recovered.post(f"/api/member/classes/{cannot_book['id']}/bookings", expected=(403, 409))
    expired_client = Client()
    expired_phone = "01000008941"
    expired_receipt = expired_client.post(left_path + "/auth/register", {
        "name": "Expired QA Fixture", "phone": expired_phone, "password": MEMBER,
    }, expected=202)
    expired_link = next(link for link in a.call("/api/member-staff/links")
                        if link["name"] == "Expired QA Fixture")
    expired_member = reception.post(f"/api/member-staff/links/{expired_link['id']}/approve",
                                     {"reviewCode": expired_receipt["reviewCode"]})
    expired_sub = a.post("/api/memberships", {
        "memberId": expired_member["memberId"], "planId": plan["id"],
        "startDate": (today - timedelta(days=10)).isoformat(),
    }, expected=201)
    a.post("/api/payments", {"membershipId": expired_sub["id"], "amount": 100, "method": "CASH"},
           expected=201)
    assert expired_client.post(left_path + "/auth/login", {"phone": expired_phone, "password": MEMBER})["memberId"] == expired_member["memberId"]
    assert expired_client.call("/api/member/memberships")[0]["status"] == "EXPIRED"
    expired_client.post(f"/api/member/classes/{can_book['id']}/bookings", expected=(403, 409))
    expired_client.post("/api/member/check-in-code", expected=(403, 409))
    request_args = {"planId": plan["id"], "method": "CASH", "reference": "Staged renewal"}
    renewal = expired_client.post("/api/member/requests", request_args)
    assert renewal["status"] == "PENDING"
    assert expired_client.post("/api/member/requests", request_args)["id"] == renewal["id"]
    expired_client.post("/api/member/check-in-code", expected=(403, 409))
    payments_before_approval = len(a.call("/api/payments"))
    review_path = f"/api/member-staff/requests/{renewal['id']}/approve"
    assert reception.post(review_path)["status"] == "APPROVED"
    assert reception.post(review_path)["status"] == "APPROVED"
    assert len(a.call("/api/payments")) == payments_before_approval + 1
    assert expired_client.post("/api/member/check-in-code")["token"]
    print("PASS: expired account stays readable; pending renewal does not permit entry; confirmation restores it once.")
    a.put("/api/gym-settings", {"bookingsEnabled": False}, expected=409)
    recovered.call(f"/api/member/classes/{can_book['id']}/bookings/{first_booking['id']}", method="DELETE", expected=204)
    a.put("/api/gym-settings", {"bookingsEnabled": False})
    assert signup.call(left_path)["bookingsEnabled"] is False
    assert b.call("/api/gym-settings")["bookingsEnabled"] is True
    recovered.post(f"/api/member/classes/{can_book['id']}/bookings", expected=(403, 409))
    print("PASS: optional classes per tenant and membership covers class date.")

    qr = recovered.post("/api/member/check-in-code")
    assert qr.get("token") and qr.get("expiresAt")
    # Exercise concurrent legitimate scans, simulating two reception tabs. Keep separate HTTP/cookie objects.
    def scan(_):
        return reception.fork().post("/api/check-ins/scan", {"token": qr["token"]},
                                     expected=(200, 201, 409))
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(scan, range(2)))
    visits = reception.call("/api/check-ins")
    assert len(visits) == 1 and visits[0]["memberId"] == legacy["id"] and visits[0]["method"] == "QR"
    assert not b.call("/api/check-ins")
    a.post(f"/api/check-ins/{visits[0]['id']}/void", {"reason": "Corrected staged scan"},
           expected=(200, 204))
    manual = reception.post("/api/check-ins", {"memberId": legacy["id"]}, expected=(200, 201))
    assert manual["id"] != visits[0]["id"] and manual["method"] == "MANUAL"
    assert len([v for v in a.call("/api/check-ins") if not v.get("voidedAt")]) == 1

    recovery_hist = a.call("/api/payments")
    a.post(f"/api/members/{legacy['id']}/archive")
    recovered.call("/api/member/auth/me", expected=(401, 403, 409))
    assert a.call("/api/payments") == recovery_hist, "Member archive removed financial history."
    a.post(f"/api/members/{legacy['id']}/restore")
    assert not next(m for m in a.call("/api/members") if m["id"] == legacy["id"])["archived"]
    print("PASS: QR/manual check-in, concurrent deduplication, correction, member archive and financial retention.")

    ops.put(f"/api/platform/admin/gyms/{left}", {"name": "QA Gym Renamed"})
    entry = next(g for g in ops.call("/api/platform/admin/gyms") if g["gymSlug"] == left)
    assert entry["gymName"] == "QA Gym Renamed"
    ops.post(f"/api/platform/admin/gyms/{left}/archive", {"reason": "Staging lifecycle check"})
    assert next(g for g in ops.call("/api/platform/admin/gyms") if g["gymSlug"] == left)["archived"]
    signup.call(left_path, expected=(403, 404))
    assert not next(g for g in ops.call("/api/platform/admin/gyms") if g["gymSlug"] == right)["archived"]
    ops.post(f"/api/platform/admin/gyms/{left}/unarchive", {"reason": "Staging rollback check"})
    assert signup.call(left_path)["gymName"] == "QA Gym Renamed"
    print("PASS: platform edit/archive/restore with public and other tenant unaffected.")
    if fixture := os.environ.get("QA_BROWSER_FIXTURE"):
        browser_slug = "qa-browser"
        ops.post("/api/platform/admin/gyms", {
            "gymSlug": browser_slug, "gymName": "QA Browser Gym", "username": "qa_owner",
            "displayName": "Browser Owner", "password": OWNER,
        }, expected=201)
        Path(fixture).write_text(json.dumps({
            "url": os.environ["QA_BROWSER_URL"], "gymSlug": browser_slug,
            "username": "qa_owner", "password": OWNER,
        }), encoding="utf-8")
        print("Ready: independent synthetic browser gym (no member records).")


if __name__ == "__main__":
    if sys.argv == [__file__, "--restored-baseline-fixture"]:
        restored_baseline_fixture()
    elif len(sys.argv) == 1:
        release_scenarios()
    else:
        raise SystemExit("Unknown release test mode.")
