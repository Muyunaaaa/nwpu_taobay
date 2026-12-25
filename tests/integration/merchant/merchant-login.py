"""Exercise real merchant login only in an explicitly labelled, disposable Compose stack.

The private slider fixture is read inside the isolated Redis container; no answer or
alternate authentication path is added to the application. Never target shared data.
"""
import argparse
import json
import re
import secrets
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request

PASSWORD = "Merchant_61"
# Public fixture password, BCrypt cost 12. This account is created only in disposable tests.
PASSWORD_HASH = "$2b$12$3C7I23Q7kDlQQ43dHX/AAeDZgfhrI2HA29JOgZZfKMnxbdXrAy2YK"
AUTH = "/mall4cloud_auth"
LABEL = "io.taobay.integration-test"


def main():
    if not __debug__:
        raise SystemExit("Run without Python optimization (-O/-OO/PYTHONOPTIMIZE); assertions execute acceptance checks")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--engine", choices=["docker", "podman"], default="docker")
    parser.add_argument("--project", required=True, help="Dedicated taobay-ci-* or taobay-test-* project")
    for service in ("mysql", "redis", "auth", "gateway"):
        parser.add_argument(f"--{service}-container", required=True)
    parser.add_argument("--redis-port", type=int, default=6379, help="Redis listening port inside its test container")
    parser.add_argument("--auth-url", default="http://127.0.0.1:9101")
    parser.add_argument("--gateway-url", default="http://127.0.0.1:8080")
    args = parser.parse_args()
    if not re.fullmatch(r"taobay-(ci|test)-[a-z0-9-]+", args.project):
        parser.error("Use a dedicated taobay-ci-* or taobay-test-* project")

    def command(*parts, input=None):
        result = subprocess.run([args.engine, *parts], input=input, text=True, capture_output=True, timeout=30)
        if result.returncode:
            raise AssertionError("Isolated container operation failed (output withheld)")
        return result.stdout.strip()

    def require(condition, message):
        if not condition:
            raise RuntimeError(message)

    # Validate every container before any HTTP, SQL or private-cache access.
    for service in ("mysql", "redis", "auth", "gateway"):
        container = getattr(args, service + "_container")
        info = json.loads(command("inspect", container))[0]
        labels = info.get("Config", {}).get("Labels") or {}
        require(labels.get(LABEL) == "true", "Refusing container without explicit integration-test label")
        project = labels.get("com.docker.compose.project") or labels.get("io.podman.compose.project")
        require(project == args.project, "Refusing container outside the dedicated test project")
        compose_service = labels.get("com.docker.compose.service") or labels.get("io.podman.compose.service")
        require(compose_service == service and info["State"]["Running"], "Wrong or stopped test service")
        if service == "redis" and info.get("HostConfig", {}).get("NetworkMode") == "host":
            cmd = info["Config"].get("Cmd") or []
            port_index = cmd.index("--port") + 1 if "--port" in cmd else None
            listening_port = int(cmd[port_index]) if port_index is not None else 6379
            require(args.redis_port == listening_port, "Redis port must match the isolated host-network container")
        if service in ("auth", "gateway"):
            url = urllib.parse.urlsplit(getattr(args, service + "_url"))
            require(url.scheme == "http" and url.hostname == "127.0.0.1" and url.path in ("", "/")
                    and not url.query and not url.fragment and not url.username and not url.password,
                    "HTTP addresses must be plain loopback URLs")
            port = "9101/tcp" if service == "auth" else "8080/tcp"
            bindings = info["NetworkSettings"]["Ports"].get(port) or []
            published = any(b["HostIp"] == "127.0.0.1" and int(b["HostPort"]) == url.port for b in bindings)
            # Rootless Podman may require host networking; verify the container's explicit bind and port.
            env = dict(item.split("=", 1) for item in info["Config"].get("Env", []) if "=" in item)
            host_bound = (info.get("HostConfig", {}).get("NetworkMode") == "host"
                          and env.get("SERVER_ADDRESS") == "127.0.0.1"
                          and env.get("SERVER_PORT") == str(url.port))
            require(published or host_bound, "HTTP address must match the selected isolated service binding")

    def sql(statement):
        return command("exec", "-i", args.mysql_container, "bash", "-c",
                       'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot -N -B', input=statement)

    def redis(*parts):
        return command("exec", args.redis_container, "redis-cli", "-p", str(args.redis_port), "--raw", *parts)

    def request(path, body=None, token=None, method=None, base=None):
        headers = {"Content-Type": "application/json", "User-Agent": "Taobay merchant isolated integration"}
        if token:
            headers["Authorization"] = "Bearer " + token
        data = None if body is None else json.dumps(body).encode()
        req = urllib.request.Request((base or args.auth_url) + path, data, headers, method=method)
        try:
            response = urllib.request.urlopen(req, timeout=15)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None

    for base in (args.auth_url, args.gateway_url):
        for _ in range(60):
            try:
                if (request("/actuator/health", base=base)[1] or {}).get("status") == "UP":
                    break
            except (OSError, ValueError):
                pass
            time.sleep(2)
        else:
            raise AssertionError("Test service did not become healthy")

    staff = str(8_000_000_000_000_000 + secrets.randbelow(900_000_000_000_000))
    shop = str(7_000_000_000_000_000 + secrets.randbelow(900_000_000_000_000))
    username = "smoke_" + secrets.token_hex(5)
    tracked = set()

    def ticket_key(realm, token):
        key = realm + ":{" + token.split(".")[0] + "}"
        tracked.add(key)
        return key

    def login(password=PASSWORD, base=None):
        status, body = request(AUTH + "/ua/login", {"actorType": "MERCHANT", "username": username,
                                                    "password": password}, base=base)
        if status == 200:
            assert "accessToken" not in body and body["nextAction"] == "SLIDER"
            assert body["actorType"] == "MERCHANT" and 0 < body["expiresIn"] <= 120
            ticket_key("merchant:password-check", body["loginTicket"])
        return status, body

    def challenge(base=None):
        status, begin = login(base=base)
        assert status == 200, "Real multishop BCrypt verification failed"
        assert request(AUTH + "/a/session", token=begin["loginTicket"])[0] == 401
        status, captcha = request(AUTH + "/ua/captcha/get", {"loginTicket": begin["loginTicket"]}, base=base)
        assert status == 200 and "accessToken" not in captcha
        assert request(AUTH + "/ua/captcha/get", {"loginTicket": begin["loginTicket"]})[0] == 401
        assert request(AUTH + "/a/session", token=captcha["verificationTicket"])[0] == 401
        ticket_key("merchant:captcha-check", captcha["verificationTicket"])
        image = captcha["captcha"]
        assert image["type"] == "SLIDER" and image["backgroundImage"] and image["templateImage"]
        assert "randomX" not in image and "percentage" not in image
        cache_key = "merchant:slider:" + image["id"]
        tracked.add(cache_key)
        # Test-owned Redis is the fixture authority; no application bypass is involved.
        private = json.loads(redis("GET", cache_key))
        target = round(float(private["percentage"]) * image["backgroundImageWidth"])
        now = int(time.time() * 1000)
        track = {"bgImageWidth": image["backgroundImageWidth"], "bgImageHeight": image["backgroundImageHeight"],
                 "templateImageWidth": image["templateImageWidth"], "templateImageHeight": image["templateImageHeight"],
                 "startTime": now, "stopTime": now + 1000,
                 "trackList": [{"x": 0, "y": 0, "t": 0, "type": "down"},
                               {"x": target // 2, "y": 0, "t": 500, "type": "move"},
                               {"x": target, "y": 0, "t": 1000, "type": "up"}]}
        return {"verificationTicket": captcha["verificationTicket"], "track": track}

    def session(base=None):
        payload = challenge(base)
        status, body = request(AUTH + "/ua/captcha/check", payload, base=base)
        assert status == 200 and body["session"]["staffId"] == staff and body["session"]["shopId"] == shop
        assert body["session"]["actorType"] == "MERCHANT" and body["expiresIn"] == 900
        token = body["accessToken"]
        ticket_key("merchant:session", token)
        assert request(AUTH + "/ua/captcha/check", payload)[0] == 401
        return token

    assert sql(f"SELECT COUNT(*) FROM taobay_multishop.shop_staff WHERE staff_id={staff};") == "0"
    sql(f"""START TRANSACTION;
        INSERT INTO taobay_multishop.shop_staff (staff_id,shop_id,nickname,avatar,employee_number,phone)
        VALUES ({staff},{shop},'Isolated smoke','','{username}','13800000061');
        INSERT INTO taobay_multishop.shop_staff_account (staff_id,username,password_hash,status)
        VALUES ({staff},'{username}','{PASSWORD_HASH}',1); COMMIT;""")
    try:
        assert request("/internal/merchant-sessions/introspect", {"token": "invalid"})[0] == 403
        assert login("Wrong_61")[0] == 401
        status, expired = login()
        assert status == 200
        redis("EXPIRE", ticket_key("merchant:password-check", expired["loginTicket"]), "0")
        assert request(AUTH + "/ua/captcha/get", {"loginTicket": expired["loginTicket"]})[0] == 401
        assert sql(f"SELECT COUNT(*) FROM taobay_auth.merchant_login_audit WHERE staff_id={staff};") == "0"
        wrong = challenge()
        wrong["track"]["trackList"][-1]["x"] = 1000000
        assert request(AUTH + "/ua/captcha/check", wrong)[0] == 401
        assert request(AUTH + "/ua/captcha/check", wrong)[0] == 401
        assert sql(f"SELECT COUNT(*) FROM taobay_auth.merchant_login_audit WHERE staff_id={staff};") == "0"
        token = session(args.gateway_url)
        for base in (args.auth_url, args.gateway_url):
            assert request(AUTH + "/a/session", token=token, base=base)[0] == 200
        assert request("/mall4cloud_user/a/user/ma/user_detail_info", token=token, base=args.gateway_url)[0] == 401
        status, refreshed = request(AUTH + "/ua/token/refresh", token=token, method="POST")
        assert status == 200 and refreshed["accessToken"] != token
        assert request(AUTH + "/a/session", token=token)[0] == 401
        token = refreshed["accessToken"]
        assert request(AUTH + "/ua/login_out", token=token, method="POST")[0] == 204
        assert request(AUTH + "/a/session", token=token)[0] == 401
        token = session()
        pending = challenge()
        sql(f"UPDATE taobay_multishop.shop_staff_account SET credential_version=credential_version+1 WHERE staff_id={staff};")
        assert request(AUTH + "/a/session", token=token)[0] == 401
        assert request(AUTH + "/ua/captcha/check", pending)[0] == 401
        token = session()
        sql(f"UPDATE taobay_multishop.shop_staff_account SET status=0 WHERE staff_id={staff};")
        assert request(AUTH + "/a/session", token=token)[0] == 401
        assert login()[0] == 401
        sql(f"UPDATE taobay_multishop.shop_staff_account SET status=1 WHERE staff_id={staff};")
        # A successful password stage resets previous failures; now verify the fifth-failure lock.
        assert login()[0] == 200
        for _ in range(4):
            assert login("Wrong_61")[0] == 401
        assert login("Wrong_61")[0] == 423 and login()[0] == 423
        assert sql(f"SELECT COUNT(*) FROM taobay_auth.merchant_login_audit WHERE staff_id={staff};") == "3"
        print("PASS: real merchant password/slider login, audit, replay, refresh/logout, live version/status and member isolation")
    finally:
        sql(f"DELETE FROM taobay_auth.merchant_login_audit WHERE staff_id={staff} AND shop_id={shop};")
        sql(f"DELETE FROM taobay_multishop.shop_staff WHERE staff_id={staff} AND shop_id={shop};")
        tracked.update((f"merchant:login:{{{username}}}:failures", f"merchant:login:{{{username}}}:lease"))
        if tracked:
            redis("DEL", *sorted(tracked))


if __name__ == "__main__":
    main()
