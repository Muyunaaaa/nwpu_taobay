# Testing and acceptance

[简体中文](README.md) | **English**

## Layout and execution scope

Run commands from the repository root. Development and deployment helpers are documented in [scripts](../scripts/README.en.md).

| Location | Purpose | Requirements |
|---|---|---|
| `backend/services/<service>/src/test/java/` | Service-level Java tests | Maven; auth/user database and code tests also need Docker |
| `backend/gateway/src/test/java/` | Gateway health and routing tests | Maven |
| `tests/scripts/registration/` | Registration script regression tests | PowerShell 5.1/7; stubbed Docker, no network or secrets |
| `tests/integration/merchant/` | Real merchant login acceptance | Python 3; isolated merchant login stack with dedicated test labels |
| `tests/integration/registration/` | Real registration infrastructure checks | Python 3 and deployed dependencies |
| `tests/manual/registration/` | Real-phone registration acceptance | Interactive, potentially billable; excluded from automated CI |

Java tests retain Maven's standard source layout and existing packages. Test classes distinguish health checks, persistence, registration, codes and provider adapters.

## Script regression tests

Run `powershell.exe -NoProfile -File tests/scripts/registration/live-sms-stack.Tests.ps1` for 15 endpoint precedence/rejection, warning tolerance, environment restoration and credential-free lifecycle scenarios. It executes the real entry script in a temporary fixture with a Docker stub, without accessing containers or SMS credentials. Both script suites support Windows PowerShell 5.1 and PowerShell 7.

Run `powershell.exe -NoProfile -File tests/scripts/registration/live-sms-images.Tests.ps1` (or PowerShell 7) for six offline image preparation scenarios: cache reuse, primary download, fallback, both registries failing, tag failure and forced refresh. Docker is stubbed; no network, credentials or SMS are involved. Use `scripts/registration/live-sms-stack.ps1 prepare` for a real environment check. See the [live SMS runbook](../deploy/live-sms.md).

## Java tests and CI

[Backend CI](../.github/workflows/backend-ci.yml) runs for pull requests and pushes to master. **Backend verification** uses JDK 17 to build and test the backend, then builds product/gateway containers and checks health. **Script verification** runs the script suites in Windows PowerShell 5.1 and PowerShell 7. A Maven test checks gateway routing. CI does not publish images or deploy the marketplace.

See the [development guide](../DEVELOPMENT.en.md) for local test commands.

The user and auth tests each start a disposable MySQL 8.4 instance using Testcontainers. Start Docker and run `.\backend\mvnw.cmd -f backend/pom.xml -pl "services/user,services/auth" -am test` from the repository root. Compose and deploy/.env are not required. The first run needs access to the container images; test databases are discarded after the test process ends.

## Infrastructure integration checks

The same check also builds and starts real MySQL, Redis, Leaf, auth, user and biz through the registration override. `registration-infrastructure.py` concurrently requests 2500 Leaf IDs across multiple segments, then checks another 2500 after restart for reuse. CI also verifies a Redis AOF marker survives restart, internal endpoints authenticate callers, and a missing SMS provider returns 503. It substitutes no production SMS sender and makes no claim of successful registration through a real SMS provider.

Against an isolated registration test stack, set `REGISTRATION_SERVICE_TOKEN` and run `python3 tests/integration/registration/registration-infrastructure.py --state-file <temporary-path>`. Restart Leaf and rerun with the same path and `--after-restart`. Use `--leaf-url`, `--auth-url`, `--user-url`, `--biz-url` for other ports. See the [deployment instructions](../deploy/README.en.md) for startup and existing-database initialization.

## Manual live SMS acceptance

After following the [runbook](../deploy/live-sms.md), run `./tests/manual/registration/test-live-registration.ps1`. It requests confirmation before a potentially billable send and prompts for the code received on the phone. Use `-SkipSend` to register using an already-issued Taobay code. Never include this manual script in automatic CI.

## Merchant login integration acceptance

`tests/integration/merchant/merchant-login.py` uses real auth, multishop, MySQL, Redis and gateway services to verify the design §3.4.1 sequence: password verification → slider → login. Coverage includes rejecting both challenge tickets as sessions, real image generation and slider validation, ticket replay, refresh/logout, auditing, five-failure lockout, live account disablement and credential-version invalidation, and rejection of merchant tokens by member-profile APIs.

The script requires an explicitly labelled disposable stack: the Compose project must be named `taobay-ci-*` or `taobay-test-*`; mysql, redis, auth and gateway containers must have `io.taobay.integration-test=true` and matching Compose project/service labels. HTTP addresses must match the selected containers' loopback published ports. For Podman host networking, explicitly set `SERVER_ADDRESS=127.0.0.1` and matching `SERVER_PORT` values. All checks run before data access. A successful track is constructed from private generation data inside the isolated Redis container; no application bypass is added and no answer or token is printed. Random staff/shop identifiers isolate fixture rows; cleanup removes only this run's rows and cache keys. Do not add these test labels to shared development databases.

Start `compose.yaml`, `compose.registration.yaml`, `compose.multishop.yaml` and a test-only override with labels and dedicated volumes, then run:

```sh
python3 tests/integration/merchant/merchant-login.py \
  --project taobay-test-example \
  --mysql-container <mysql-container> --redis-container <redis-container> \
  --auth-container <auth-container> --gateway-container <gateway-container>
```

Add `--engine podman` for Podman; use `--auth-url` and `--gateway-url` for custom ports, and `--redis-port` for the Redis port inside its container. CI generates a dedicated project, volumes and temporary passwords, runs this acceptance check, and removes its dedicated volumes afterwards. No SMS provider is needed, and no SMS or payment request is sent.

## Platform product catalog checks

With a Docker-compatible runtime available, run `sh backend/mvnw -f backend/pom.xml -pl services/product -am test` from the repository root (Windows: `backend\mvnw.cmd`). `PlatformProductAttributeTests`, `ProductBrandTests` and `ProductPlatformCategoryTests` exercise database validation, global category references, three-level limits, cross-shop unpublishing and transactional audits. `ProductPlatformAccessTests` and `ProductPlatformCatalogHttpTests` check independent platform authorization, explicit realm selection and HTTP contracts with isolated upstream fixtures. These fixtures are not real platform→RBAC→auth acceptance. Verification results are recorded in the corresponding PR and CI.

## Merchant product entry checks

Run `sh backend/mvnw -f backend/pom.xml -pl services/product -am test` with a Docker-compatible runtime available (Windows: `backend\mvnw.cmd`). Publication tests live in the existing product test directory. `ProductPublicationMigrationTests` checks legacy schema compatibility; `ProductPublicationIdsTests` checks Leaf ID contracts; `ProductPublicationReferenceTests` checks product references and catalog deletion protection. `ProductPublicationTests` covers exact money/public-detail compatibility, attribute/category/brand validation, SKU combinations and identity retention, nondecreasing inventory, unpublished edits without republication, audit rollback, HTTP authorization/ownership/strict parsing, legacy metadata guards and serialization with category disabling. Run the complete module suite when validating publication changes. Use dedicated test databases and isolated upstream fixtures; never load sample products into shared development data. Tests and endpoint readback do not establish a complete frontend, search or trading acceptance flow. Record execution results in the corresponding PR/CI.

## Merchant product quick-edit checks

Run `sh backend/mvnw -f backend/pom.xml -pl services/product -am test` with a Docker-compatible runtime available (Windows: `backend\mvnw.cmd`). `ProductQuickEditTests` covers updates limited to submitted fields, SKU identity/publication-state retention, exact yuan-to-fen conversion, nondecreasing inventory and total-stock recalculation, shop/SKU ownership, explicit legacy-migration guards, strict HTTP parsing/exact authorization, atomic audit rollback, and current committed-stock validation after waiting for catalog locks. `ProductQuickEditAvailabilityTests` checks database/transaction failures return 503 without connection details and retain no-store responses. Use isolated databases/upstream fixtures and record results in PR/CI; these checks do not establish search, violation re-listing approval, frontend or order/payment acceptance. The contribution guide still requires full backend `verify` before committing.

## Product deletion checks

`ProductRouteTests` uses the real gateway and a local HTTP fixture to check fixed-length/streamed DELETE form bodies and query strings are forwarded separately, preventing bodies from becoming query parameters. Run `sh backend/mvnw -f backend/pom.xml -pl gateway -am test`.

Run `sh backend/mvnw -f backend/pom.xml -pl services/product -am test` with a Docker-compatible runtime available (Windows: `backend\mvnw.cmd`). `ProductDeletionTests` uses isolated MySQL/upstream fixtures to check exact merchant/platform authorization and realm separation, authorization before strict parsing (including form/streamed bodies and invalid media types), shop ownership, platform deletion of unknown-owner legacy products, deletion of owned legacy products, multi-SKU/attribute-reference cleanup and audits, repeated deletion returning 404, full rollback on real foreign-key conflicts or audit failure, current SKU rereads after catalog/shop lock waits, and retained cart snapshots/ADD receipts with invalid quotes. `ProductDeletionAvailabilityTests` checks database/transaction faults return 503 without connection details and retain no-store responses. Do not add sample data to shared development databases. Record results in PR/CI and run full backend `verify` before committing. These checks do not establish publication approval, search, frontend or order/payment acceptance.

## Product publication and violation review checks

Run `sh backend/mvnw -f backend/pom.xml -pl services/product -am test` with a Docker-compatible runtime available (Windows: `backend\\mvnw.cmd`). `ProductLifecycleTests` uses isolated MySQL/upstream fixtures to check ordinary publication changes, platform violation takedown, private reasons, prevention of review bypass, application/approval/rejection/reapplication after saving, decision retries/old-application conflicts, pending full/quick edits making applications stale, category/ancestor/brand/attribute/SKU validation, category cascades retaining review metadata without automatic restoration, legacy ownership, public/cart visibility, exact dual-realm authorization and strict raw-request handling, real audit-constraint rollback, current revision/application rereads after lock waits, and no new Leaf calls. `ProductLifecycleMigrationTests` checks V12→V13 legacy defaults/database moderation constraints. `ProductLifecycleAvailabilityTests` checks database/transaction faults return 503 without connection details and retain no-store responses. Use dedicated data rather than shared development databases; record actual results in PR/CI. Run full backend `verify` before committing. These checks do not establish search, aggregate-price, frontend or order/payment acceptance.

## SKU reservation checks

Start Docker Desktop. In the IDE test view run `SkuStockLockTests`, `SkuStockLockMigrationTests` and `ProductPublicationTests` in product, and `ProductRouteTests` in gateway. For limited container memory, set `-Dspring.test.context.cache.maxSize=2` in the test VM options to keep fewer temporary databases alive.

Checks cover V13 upgrades, sellable and physical quantities, multi-shop rollback, concurrent attempts to buy the last unit, payment versus cancellation, retries, expiry, edits and deletion, cart invalidation, member isolation and gateway header removal. They use temporary MySQL and simulated upstream identities without a real order secret. Live order and payment integration awaits the corresponding services.

## Member cart checks

Run `sh backend/mvnw -f backend/pom.xml -pl services/product -am test` with a Docker-compatible runtime available (Windows: `backend\mvnw.cmd`). `ProductMemberAccessTests` and `ProductMemberAuthorizationContractTests` check the existing self-profile contract, real member realm/account-state boundary and dependency-error handling with isolated fixtures. `ProductCartMigrationTests` checks V12 persistence and snapshot retention after product deletion. `MemberShoppingCartTests` covers cart domain behavior, including persistence/merging, quantity and selection updates, ownership-safe batch operations, ADD replay, invalid snapshots after SKU deletion, exact legacy-price conversion and selected original-price totals. `MemberShoppingCartAvailabilityTests` verifies database and transaction infrastructure faults return 503 without exposing connection details. Use isolated databases/dependencies; these checks do not substitute for full order/payment acceptance. Record run results in PR/CI.
