"""Exercise deployed Leaf/auth/biz; never substitutes a production SMS sender."""
import argparse
import concurrent.futures
import json
import os
from pathlib import Path
import time
import urllib.error
import urllib.request


def request(url, body=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["X-Registration-Service-Token"] = token
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(url, data, headers)
    try:
        with urllib.request.urlopen(req, timeout=10) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as response:
        return response.code, response.read()


def healthy(base):
    deadline = time.monotonic() + 90
    while time.monotonic() < deadline:
        try:
            status, body = request(base + "/actuator/health")
            if status == 200 and json.loads(body)["status"] == "UP":
                return
        except (OSError, ValueError):
            pass
        time.sleep(1)
    raise AssertionError("Service did not become healthy: " + base)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--leaf-url", default="http://127.0.0.1:9115")
    parser.add_argument("--auth-url", default="http://127.0.0.1:9101")
    parser.add_argument("--biz-url", default="http://127.0.0.1:9000")
    parser.add_argument("--user-url", default="http://127.0.0.1:9105")
    parser.add_argument("--state-file", type=Path, required=True)
    parser.add_argument("--after-restart", action="store_true")
    args = parser.parse_args()
    healthy(args.leaf_url)

    def allocate(_):
        status, body = request(args.leaf_url + "/api/segment/get/member")
        assert status == 200, "Leaf allocation failed"
        value = int(body)
        assert value > 0, "Leaf returned a nonpositive ID"
        return value

    # Cross multiple upstream segments under concurrent load.
    with concurrent.futures.ThreadPoolExecutor(max_workers=16) as pool:
        ids = list(pool.map(allocate, range(2500)))
    assert len(set(ids)) == len(ids), "Leaf returned duplicate IDs"
    assert request(args.leaf_url + "/api/segment/get/missing")[0] == 503
    if args.after_restart:
        assert min(ids) > int(args.state_file.read_text()), "Leaf reused an ID after restart"
        print("PASS: Leaf remains unique across restart and segment boundaries")
        return
    args.state_file.write_text(str(max(ids)))

    for base in [args.auth_url, args.biz_url, args.user_url]:
        healthy(base)
    assert request(args.auth_url + "/internal/registration-codes/consume", {
        "phone": "13800000061", "purpose": "REGISTER", "code": "123456"
    })[0] == 403
    message = {"phone": "13800000061", "code": "123456", "validForSeconds": 600}
    assert request(args.biz_url + "/internal/sms/registration", message)[0] == 403
    token = os.environ["REGISTRATION_SERVICE_TOKEN"]
    assert request(args.biz_url + "/internal/sms/registration", message, token)[0] == 503
    assert request(args.auth_url + "/mall4cloud_auth/ua/sms/send", {
        "phone": "13800000061", "purpose": "REGISTER"
    })[0] == 503, "Unconfigured SMS provider must not report delivery success"
    print("PASS: real Leaf segment allocation, internal authentication and unconfigured SMS failure")


if __name__ == "__main__":
    main()
