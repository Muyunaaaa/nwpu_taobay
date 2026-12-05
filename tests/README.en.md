# Testing and acceptance

[简体中文](README.md) | **English**

## GitHub CI

[Backend CI](../.github/workflows/backend-ci.yml) runs for pull requests and pushes to master. **Backend verification** uses JDK 17 to build and test the entire backend. It then builds product and gateway containers from the packaged JARs and checks their HTTP health endpoints. A Maven test separately checks that the gateway preserves request paths and query parameters. CI does not publish images or deploy the marketplace.

See the [development guide](../DEVELOPMENT.en.md) for local test commands.

The user and auth tests each start a disposable MySQL 8.4 instance using Testcontainers. Start Docker and run `.\backend\mvnw.cmd -f backend/pom.xml -pl "services/user,services/auth" -am test` from the repository root. Compose and deploy/.env are not required. The first run needs access to the container images; test databases are discarded after the test process ends.

The same check also builds and starts real MySQL, Redis, Leaf, auth, user and biz through the registration override. `registration-infrastructure.py` concurrently requests 2500 Leaf IDs across multiple segments, then checks another 2500 after restart for reuse. CI also verifies a Redis AOF marker survives restart, internal endpoints authenticate callers, and a missing SMS provider returns 503. It substitutes no production SMS sender and makes no claim of successful registration through a real SMS provider.

Against an isolated registration test stack, set `REGISTRATION_SERVICE_TOKEN` and run `python3 tests/registration-infrastructure.py --state-file <temporary-path>`. Restart Leaf and rerun with the same path and `--after-restart`. Use `--leaf-url`, `--auth-url`, `--user-url`, `--biz-url` for other ports. See the [deployment instructions](../deploy/README.en.md) for startup and existing-database initialization.

Password login is also covered by `LoginFlowTests` (real MySQL/Redis with a credential HTTP fixture) and `CredentialEndpointTests` (real BCrypt). CI additionally runs `member-login.py`: it allocates a fixture ID through Leaf, inserts two BCrypt accounts with a public test password, and exercises real auth/user login, member snapshot, auditing, five-failure lockout, refresh and logout before deleting the test accounts and audits. CI then stops Redis and checks that auth, direct user and gateway member validation return 503 on storage failure. Run it only against a disposable stack, never shared development or production databases; SMS registration remains incomplete. Example: `python3 tests/member-login.py --mysql-container <disposable MySQL container ID>`. Add `--engine podman` for Podman and use `--auth-url`, `--user-url`, `--leaf-url`, `--gateway-url` for alternate ports. Redis lockout data is discarded with the temporary stack. This paragraph translates the Chinese README.

`MemberAuthorizationTests` checks self-data isolation, untrusted identity headers, rejection of account selectors, disabled/deleted accounts, default denial and dependency errors. Auth inspection tests use real Redis for immediate invalidation on rotation, expiry and logout. `member-login.py` exercises real auth/user/Leaf/gateway calls: two members see only their own data, shoppers cannot access merchant endpoints, profile updates are immediately visible, and rotated/logged-out tokens fail through both direct and gateway access. Gateway defaults to port 8080; override with `--gateway-url`. Address ownership handlers and complete RBAC remain pending; these tests do not establish authorization for all business APIs. This paragraph translates the Chinese README.
