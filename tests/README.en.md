# Testing and acceptance

[简体中文](README.md) | **English**

## GitHub CI

Run `powershell.exe -NoProfile -File tests/live-sms-images.Tests.ps1` (or PowerShell 7) for six offline image preparation scenarios: cache reuse, primary download, fallback, both registries failing, tag failure and forced refresh. Docker is stubbed; no network, credentials or SMS are involved. Use `scripts/live-sms-stack.ps1 prepare` for a real environment check. See the [live SMS runbook](../deploy/live-sms.md).

[Backend CI](../.github/workflows/backend-ci.yml) runs for pull requests and pushes to master. **Backend verification** uses JDK 17 to build and test the entire backend. It then builds product and gateway containers from the packaged JARs and checks their HTTP health endpoints. A Maven test separately checks that the gateway preserves request paths and query parameters. CI does not publish images or deploy the marketplace.

See the [development guide](../DEVELOPMENT.en.md) for local test commands.

The user and auth tests each start a disposable MySQL 8.4 instance using Testcontainers. Start Docker and run `.\backend\mvnw.cmd -f backend/pom.xml -pl "services/user,services/auth" -am test` from the repository root. Compose and deploy/.env are not required. The first run needs access to the container images; test databases are discarded after the test process ends.

The same check also builds and starts real MySQL, Redis, Leaf, auth, user and biz through the registration override. `registration-infrastructure.py` concurrently requests 2500 Leaf IDs across multiple segments, then checks another 2500 after restart for reuse. CI also verifies a Redis AOF marker survives restart, internal endpoints authenticate callers, and a missing SMS provider returns 503. It substitutes no production SMS sender and makes no claim of successful registration through a real SMS provider.

Against an isolated registration test stack, set `REGISTRATION_SERVICE_TOKEN` and run `python3 tests/registration-infrastructure.py --state-file <temporary-path>`. Restart Leaf and rerun with the same path and `--after-restart`. Use `--leaf-url`, `--auth-url`, `--user-url`, `--biz-url` for other ports. See the [deployment instructions](../deploy/README.en.md) for startup and existing-database initialization.
