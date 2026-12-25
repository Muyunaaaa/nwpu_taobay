"""Verify password login against a disposable stack; inserts and removes two test accounts."""
import argparse
import json
import subprocess
import urllib.error
import urllib.request

import runpy
from pathlib import Path

infra = Path(__file__).parent / "integration/registration/registration-infrastructure.py"
healthy = runpy.run_path(str(infra))["healthy"]

PHONE = "13800000041"
SECOND_PHONE = "13800000042"
PROFILE = "/mall4cloud_user/a/user/ma/user_detail_info"
PASSWORD = "LoginSmoke123!"
# BCrypt cost 12 for the public test password above. Never use this account in a shared deployment.
PASSWORD_HASH = "$2a$12$Sn6XjstLho5RS782XGp7Y.l95rFQiPOAnNdHnajPPsQ5HEstehywm"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mysql-container", required=True,
                        help="MySQL container in a disposable test stack only")
    parser.add_argument("--engine", choices=["docker", "podman"], default="docker")
    parser.add_argument("--auth-url", default="http://127.0.0.1:9101")
    parser.add_argument("--user-url", default="http://127.0.0.1:9105")
    parser.add_argument("--leaf-url", default="http://127.0.0.1:9115")
    parser.add_argument("--gateway-url", default="http://127.0.0.1:8080")
    args = parser.parse_args()

    def sql(statement):
        result = subprocess.run([
            args.engine, "exec", "-i", args.mysql_container, "bash", "-c",
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot -N -B'
        ], input=statement, text=True, capture_output=True)
        if result.returncode:
            raise AssertionError("Test database operation failed")
        return result.stdout.strip()

    def request(path, body=None, token=None, method=None, base=None, extra_headers=None):
        headers = {"Content-Type": "application/json", "User-Agent": "Taobay Login Smoke"}
        headers.update(extra_headers or {})
        if token:
            headers["Authorization"] = "Bearer " + token
        data = None if body is None else json.dumps(body).encode()
        req = urllib.request.Request((base or args.auth_url) + path, data, headers, method=method)
        try:
            response = urllib.request.urlopen(req, timeout=10)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None

    def login(password, phone=PHONE):
        return request("/mall4cloud_auth/ua/login", {"phone": phone, "password": password})

    for base in [args.auth_url, args.user_url, args.leaf_url, args.gateway_url]:
        healthy(base)
    assert sql(f"SELECT COUNT(*) FROM taobay_user.member_account WHERE phone IN ('{PHONE}', '{SECOND_PHONE}');") == "0", \
        "Test phone already exists; use a fresh disposable stack"
    status, body = login(PASSWORD)
    assert status == 401 and "not registered" in body["detail"]
    with urllib.request.urlopen(args.leaf_url + "/api/segment/get/member", timeout=10) as response:
        member_id = int(response.read())
    with urllib.request.urlopen(args.leaf_url + "/api/segment/get/member", timeout=10) as response:
        second_id = int(response.read())
    assert member_id > 0 and second_id > 0 and member_id != second_id
    sql(f"""INSERT INTO taobay_user.member_account (id, phone, password_hash, registration_channel)
            VALUES ({member_id}, '{PHONE}', '{PASSWORD_HASH}', 'WEB'),
                   ({second_id}, '{SECOND_PHONE}', '{PASSWORD_HASH}', 'WEB');""")
    try:
        assert request("/mall4cloud_auth/a/session")[0] == 401
        status, body = login(PASSWORD)
        assert status == 200, "Real user BCrypt verification did not succeed"
        assert body["session"]["member"] == {
            "memberId": str(member_id), "membershipLevel": "ORDINARY", "points": "0"}
        assert body["session"]["channel"] == "WEB"
        first = body["accessToken"]
        status, other = login(PASSWORD, SECOND_PHONE)
        assert status == 200
        other_token = other["accessToken"]
        for base in [args.user_url, args.gateway_url]:
            assert request(PROFILE, base=base)[0] == 401
            status, profile = request(PROFILE, token=first, base=base,
                                      extra_headers={"X-Member-Id": str(second_id), "X-User-Id": str(second_id)})
            assert status == 200 and profile["memberId"] == str(member_id) and profile["phone"] == PHONE
            assert "password" not in json.dumps(profile)
            assert request(PROFILE + "?memberId=" + str(second_id), token=first, base=base)[0] == 400
            assert request("/mall4cloud_user/m/user/page", token=first, base=base)[0] == 403
            assert request(PROFILE, token=other_token, base=base)[1]["memberId"] == str(second_id)
        sql(f"UPDATE taobay_user.member_account SET status = 'DISABLED' WHERE id = {member_id};")
        assert request(PROFILE, token=first, base=args.user_url)[0] == 401
        sql(f"UPDATE taobay_user.member_account SET status = 'ACTIVE', points = 123 WHERE id = {member_id};")
        assert request(PROFILE, token=first, base=args.user_url)[1]["points"] == "123"
        assert request("/mall4cloud_auth/a/session", token=first)[0] == 200
        status, body = request("/mall4cloud_auth/ua/token/refresh", token=first, method="POST")
        assert status == 200
        second = body["accessToken"]
        assert first != second
        assert request("/mall4cloud_auth/a/session", token=first)[0] == 401
        for base in [args.user_url, args.gateway_url]:
            assert request(PROFILE, token=first, base=base)[0] == 401
            assert request(PROFILE, token=second, base=base)[0] == 200
        assert request("/mall4cloud_auth/a/session", token=second)[0] == 200
        assert request("/mall4cloud_auth/ua/login_out", token=second, method="POST")[0] == 204
        assert request("/mall4cloud_auth/a/session", token=second)[0] == 401
        for base in [args.user_url, args.gateway_url]:
            assert request(PROFILE, token=second, base=base)[0] == 401
        assert request("/mall4cloud_auth/ua/login_out", token=other_token, method="POST")[0] == 204
        for _ in range(4):
            assert login("Wrong123!")[0] == 401
        assert login("Wrong123!")[0] == 423
        assert login(PASSWORD)[0] == 423
        assert sql(f"SELECT COUNT(*) FROM taobay_auth.member_login_audit WHERE member_id = {member_id};") == "1"
        print("PASS: real login, audit, lockout, refresh/logout and direct/gateway member isolation")
    finally:
        sql(f"DELETE FROM taobay_auth.member_login_audit WHERE member_id IN ({member_id}, {second_id});")
        sql(f"DELETE FROM taobay_user.member_account WHERE id IN ({member_id}, {second_id}) AND phone IN ('{PHONE}', '{SECOND_PHONE}');")


if __name__ == "__main__":
    main()
