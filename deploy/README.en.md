# Local deployment

[简体中文](README.md) | **English**

Compose runs the packaged Java services and MySQL. On Windows, install and start Docker Desktop with a working WSL setup ([WSL releases](https://github.com/microsoft/WSL/releases)). Run `docker version` to check that both Client and Server respond.

## Configure the environment

Create deploy/.env before starting Compose. The [development guide](../DEVELOPMENT.en.md) describes the local setup scripts. For manual setup, choose a different random password of at least 24 letters and digits for each value. Replace every placeholder and keep the file private.

```dotenv
MYSQL_ROOT_PASSWORD=<root-password>
USER_DB_PASSWORD=<user-service-password>
AUTH_DB_PASSWORD=<auth-service-password>
```

## Start and stop

From the repository root, package the JARs first, then validate the configuration, start the containers, inspect them and stop them when finished:

```powershell
.\backend\mvnw.cmd -f backend/pom.xml package
docker compose --env-file deploy/.env -f deploy/compose.yaml config --quiet
docker compose --env-file deploy/.env -f deploy/compose.yaml up -d
docker compose --env-file deploy/.env -f deploy/compose.yaml ps
docker compose --env-file deploy/.env -f deploy/compose.yaml down
```

Linux-specific setup and production deployment are not yet documented.

## Optional registration infrastructure (translation of the Chinese README)

[Design §5.1/5.4.2 (pages 106–110)](../docs/网上商城系统--概要设计说明书.pdf#page=106) calls for Redis, Feign, biz SMS and a Meituan Leaf ID service. `compose.registration.yaml` adds Redis/Leaf and supplies service addresses, database settings and secrets for user/auth/biz. User waits for healthy dependencies. Product/gateway-only deployments do not need this override. Database fix PR #8 stays separate; the override also explicitly supplies the user database configuration needed for registration.

Add four independent random values of at least 32 letters/digits to the existing `deploy/.env`. Never commit real values:

```dotenv
LEAF_DB_PASSWORD=<leaf-database-password>
REGISTRATION_SERVICE_TOKEN=<shared-registration-service-token>
REGISTRATION_CODE_SECRET=<independent-code-hmac-secret>
LOGIN_SERVICE_TOKEN=<independent-login-service-token>
```

The local override fixes `LEAF_MEMBER_KEY` at `member`. Package the backend JARs as above, then run from the repository root:

```powershell
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml config --quiet
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml up --build -d mysql redis leaf auth user biz gateway
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml ps
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml down
```

An existing MySQL volume will not rerun initialization scripts. Before enabling Leaf for the first time, stop user and any other process writing member accounts, start MySQL with `LEAF_DB_PASSWORD`, and explicitly initialize Leaf:

```powershell
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml stop user leaf
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml up -d --wait mysql
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml exec -T mysql bash /docker-entrypoint-initdb.d/02-create-leaf.sh
```

Then use the full startup command above. The script creates `taobay_leaf`, a `leaf_app` account restricted to SELECT/UPDATE on the allocation table, and the initial `member` segment. The first ID is at least 1000000 and higher than the largest existing member ID at initialization. Existing segments are never reset. The initial offset and step of 1000 are local implementation parameters, not values mandated by the PDFs. Rerunning does not change an existing database account's password; retain its original password. Backups must restore member data and Leaf allocation state together, with the allocation watermark above all issued IDs. Never delete the allocation table or reset `max_id`.

The Leaf image downloads upstream commit `86a6441d263497b9f9ee321de13422b9c63f0c06`, verifies the archive SHA-256, and compiles the unchanged `leaf-core` segment implementation and required types. The upstream license and provenance are included. Taobay supplies only a Java 17/Spring Boot 3.5 HTTP and connection-pool adapter, preserving `GET /api/segment/get/{key}`. It implements no replacement ID algorithm and enables no Snowflake/ZooKeeper components. This is a separate deployment build outside the backend Maven reactor; build it with `docker compose ... build leaf`. First builds require GitHub and Maven Central access.

Local endpoints are Redis at `127.0.0.1:6379` and Leaf at `127.0.0.1:9115`. Redis uses AOF with synchronous writes and a dedicated volume retained by ordinary `down`. Do not use `down -v` to clean active verification-code data. This configuration is for local development and provides no external Redis authentication. Production needs separate private networking, authentication/TLS and backup configuration.

The default deployment has no active sender (503). For an opt-in, single-recipient Aliyun live registration test, see [the runbook](live-sms.md). Healthy dependencies do not prove handset delivery.

## Merchant login (optional override)

`compose.multishop.yaml` enables the multishop `shop-db` profile and its independent database. Configure an independent alphanumeric `MULTISHOP_DB_PASSWORD` of at least 24 characters and a `LOGIN_SERVICE_TOKEN` of at least 32 characters shared with auth. Follow the [shop service instructions](../backend/services/multishop/README.en.md#shop-staff-account-foundation-shop-db) to initialize an existing MySQL volume and start the service. Flyway V2 adds credential versions to existing accounts without changing V1. Every account save advances the version and invalidates previous login challenges/sessions. No default administrator or staff account is created.

Auth code now implements [merchant password-then-slider login](../backend/services/auth/README.en.md#merchant-password-then-slider-login). Password acceptance issues a single-use ticket; only successful slider verification issues a separate merchant session. Apply `compose.yaml`, `compose.registration.yaml` and `compose.multishop.yaml` in that order. The last override sets `MULTISHOP_URL=http://multishop:9103`, makes auth wait for healthy multishop and reuses the registration Redis configuration and auth health check. Auth/multishop share the login service secret. Prepare the registration settings and Leaf initialization described above, then run from the repository root:

```powershell
.\backend\mvnw.cmd -f backend/pom.xml package
$composeArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.registration.yaml', '-f', 'deploy/compose.multishop.yaml')
docker compose @composeArgs config --quiet
docker compose @composeArgs up -d --wait mysql
docker compose @composeArgs exec -T mysql bash /docker-entrypoint-initdb.d/03-create-multishop.sh
docker compose @composeArgs up --build -d mysql redis leaf biz multishop auth user gateway
docker compose @composeArgs ps
```

Existing MySQL volumes need the explicit multishop initialization above; the script does not change existing database passwords. Direct auth startup needs `MULTISHOP_URL` (default `http://localhost:9103`), Redis, the auth database and shared `LOGIN_SERVICE_TOKEN`, plus the registration configuration above. Healthy services prove dependency startup, not acceptance of the login flow.

Tianai Captcha 1.5.6 generates and verifies sliders using Redis cache across auth nodes. `MERCHANT_CAPTCHA_BACKGROUND_RESOURCES` (`merchant.captcha.background-resources`) accepts comma-separated `classpath:` / `file:` background resources; the default uses dependency-bundled artwork. Custom files must be mounted at readable paths inside auth containers. Both ticket stages share a total 120-second deadline after password acceptance; failures require password authentication again. There is no production slider bypass. Merchant identity does not grant button permissions. See the [RBAC service guide](../backend/services/rbac/README.en.md#implemented-merchant-permission-foundation) for implemented merchant permissions and deployment; external staff management and shop operational enabled-state modeling remain pending. Merchant product entry/readback/editing are described below; the full publishing scenario is not complete. Implemented catalog writes are described in the platform product catalog section below.

## Platform identity foundation (optional override)

Apply [compose.platform.yaml](compose.platform.yaml) after `compose.yaml` → `compose.registration.yaml` → `compose.multishop.yaml` → `compose.rbac.yaml`. Complete those dependencies' database/Leaf initialization first. If RBAC is not enabled yet, follow the [RBAC service guide](../backend/services/rbac/README.en.md#implemented-merchant-permission-foundation) to configure an independent `RBAC_DB_PASSWORD` and initialize existing volumes. Then add an independent `PLATFORM_DB_PASSWORD` to local `deploy/.env`, at least 24 letters/digits without reusing another database password. Platform uses `platform-db`, independent `taobay_platform` and `platform_app`, and the same `LOGIN_SERVICE_TOKEN` of at least 32 characters as auth/RBAC. The override sets auth's `PLATFORM_URL=http://platform:9112` and waits for healthy platform before auth starts.

```powershell
.\backend\mvnw.cmd -f backend/pom.xml package
$platformArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.registration.yaml', '-f', 'deploy/compose.multishop.yaml', '-f', 'deploy/compose.rbac.yaml', '-f', 'deploy/compose.platform.yaml')
docker compose @platformArgs config --quiet
docker compose @platformArgs up -d --wait mysql
docker compose @platformArgs exec -T mysql bash /docker-entrypoint-initdb.d/07-create-platform.sh
docker compose @platformArgs up -d --build platform auth rbac
docker compose @platformArgs ps
```

Existing MySQL volumes require explicit initialization; new volumes run scripts in filename order. Initialization preserves existing database account passwords. Never delete/recreate shared volumes. Flyway creates staff, accounts and audits without default platform staff/accounts/passwords/roles/grants. Initial trusted provisioning must authenticate the operator, authorize the exact action, obtain Leaf business IDs and verify staff existence; supplying operatorId alone is not authorization. See [platform](../backend/services/platform/README.en.md#platform-staff-account-foundation-platform-db), [auth](../backend/services/auth/README.en.md#platform-password-then-slider-login) and [RBAC](../backend/services/rbac/README.en.md#platform-authorization-foundation-internal-checks-and-trusted-java-provisioning). Public staff CRUD and role/menu management HTTP endpoints remain pending. Health checks do not prove acceptance of login/authorization flows.

The platform override sets platform `RBAC_URL=http://rbac:9102` and both rbac/auth `PLATFORM_URL=http://platform:9112`; platform, auth and rbac share the login service secret. Platform Flyway V2 adds the deletion outbox, and RBAC Flyway V3 adds staff tombstones. The cleanup worker defaults to enabled with a 10000 ms initial/fixed delay and batches of 50 (`platform.staff-cleanup-scheduling-enabled`, `platform.staff-cleanup-delay-ms`; environment equivalents `PLATFORM_STAFF_CLEANUP_SCHEDULING_ENABLED`, `PLATFORM_STAFF_CLEANUP_DELAY_MS`). Disabling it leaves pending cleanup in the database. Avoid cyclic `depends_on`: RBAC unavailability is bridged by durable asynchronous retries. Account deletion commits before remote role cleanup; only strict `cleaned:true` removes pending work. Keep both services reachable and scheduling enabled for eventual completion. Cleanup removes staff-role associations, not roles; it does not complete public staff CRUD. These are supplemental deployment/reliability contracts.

## Platform product catalog (optional overrides)

Use the ordered overrides `compose.yaml` → `compose.product.yaml` → `compose.registration.yaml` → `compose.multishop.yaml` → `compose.rbac.yaml` → `compose.catalog.yaml` → `compose.platform.yaml`, preparing the independent database passwords and shared login service secret first. The catalog override sets MySQL `PRODUCT_CATALOG_ENABLED=true` and product `RBAC_URL`, `LEAF_URL`, `LOGIN_SERVICE_TOKEN`; the platform override supplies auth/RBAC platform connectivity. Provision platform identity and exact catalog grants through trusted RBAC configuration; no default administrator or automatic grants are created.

For an existing MySQL volume, initialize the required databases using their existing scripts, then stop **all product writers and Leaf**, including other callers allocating Leaf IDs. Execute `/docker-entrypoint-initdb.d/06-init-product-catalog-leaf.sh`, then `/docker-entrypoint-initdb.d/08-init-platform-product-leaf.sh` and `/docker-entrypoint-initdb.d/09-init-product-publication-leaf.sh` inside MySQL with the full override set, before restarting Leaf/product. See [product deployment commands](../backend/services/product/README.en.md#deployment-and-migrations). Script 08 adds `product_brand` (minimum watermark 5000000, step 1000) and raises `product_attr` above existing platform attribute IDs, preserving higher watermarks. Script 06 also accounts for merchant attributes. Neither script changes an existing higher watermark or resets allocation rows. All three require the catalog enable flag; without it they exit without initialization. New volumes run them in filename order. Flyway V7–V9 create platform attributes/brands, category links and durable brand-status request deduplication at product startup. V9 retains the first complete response per staff/key without automatic expiry; brand deletion does not erase retry history. Brand status requests require a valid `Idempotency-Key`: reuse it for retries of one operation, and use a new key for each new operation. See the product endpoint contract. Do not delete shared volumes or reuse Leaf's cached segments across reseeding.

Shared admin paths select platform with `X-Actor-Type: PLATFORM`; this is a supplemental routing contract, still requiring a valid platform token and exact independent permissions. Brand management uses `/mall4cloud_product/platform/brand` directly. See the [platform catalog contract](../backend/services/product/README.en.md#platform-product-catalog-product-db); this deployment does not complete publishing, consumer brand APIs or frontend flows.

## Merchant product entry and editing

Use the product/catalog overrides above and initialize Leaf before issuing SPU/SKU IDs. After stopping all product writers and Leaf, run scripts 06→08→09, then restart Leaf/product. Script [09-init-product-publication-leaf.sh](../scripts/mysql/init/09-init-product-publication-leaf.sh) requires `PRODUCT_CATALOG_ENABLED=true` and initializes `product_spu`/`product_sku` above existing maximum IDs, with minimum watermarks 6000000/7000000, step 1000 and no lowering of higher watermarks. New volumes execute scripts in filename order; do not retain cached Leaf segments across reseeding.

Flyway V10 adds product publication fields, attribute references and exact per-SKU fen alongside compatible yuan storage; legacy new fields remain null. V11 adds the supplemental platform basic-attribute `required` marker, default false, independent of searchability and invalid for sales attributes. No existing migration is rewritten. Provision merchant `product:spu:create/read/update` resources bound to `POST/GET/PUT /mall4cloud_product/admin/spu`, roles and staff associations through trusted RBAC configuration. No default grants/accounts/products are created. See the [product contract](../backend/services/product/README.en.md#merchant-product-entry-readback-and-editing-product-db) for full request/readback semantics and unpublished-edit behavior. New saves go directly on sale by user confirmation; edits preserve state. Aggregate SPU minimum-price naming awaits clarification; search management pagination, the full publishing flow and frontend remain unfinished.

## Merchant product quick editing

Reuse product/catalog deployment and `product-db`; no migration, database, Leaf tag or initialization script is added. Through trusted RBAC provisioning, separately grant merchant `product:spu:update_data` bound exactly to `PUT /mall4cloud_product/m/spu/update_spu_data`, with role/staff associations. Existing full-edit grants do not automatically authorize this path. No default grants or accounts are created.

The endpoint changes only name, selling prices, nondecreasing stock and sort order, retaining publication state and SKU identities. See the [quick-edit contract](../backend/services/product/README.en.md#merchant-product-quick-editing-product-db) for method, partial-update DTO and errors. This configuration does not complete management search or frontend flows; publication and violation review are described below.

## Product deletion

Deploy gateway and product together for this increment. The gateway disables local form parsing and preserves DELETE bodies for product to reject; updating product alone is insufficient.

Reuse existing product/catalog and platform identity deployment with `product-db`; no migration, database, Leaf tag or initialization script is added. Through trusted RBAC provisioning, separately configure merchant and platform `product:spu:delete` resources bound exactly to `DELETE /mall4cloud_product/admin/spu`, with role/staff associations in each realm. Existing read, full-edit or quick-edit permissions do not automatically grant deletion. No default grants, accounts or products are created.

Absent `X-Actor-Type` or `MERCHANT` selects merchant identity; `PLATFORM` selects independent platform identity. The header never replaces real Bearer authentication and resource authorization, and there is no fallback between realms. Platform deletion requires reachable platform/RBAC/auth services and existing shared-secret configuration. See the [deletion contract](../backend/services/product/README.en.md#product-deletion-product-db) for request, ownership, hard deletion and reference protection. Cart snapshots and ADD retry receipts survive deletion; shared volumes are retained. Search, orders and frontend remain unfinished; publication and violation review are described below.

## Product publication and violation review

Reuse product/catalog and merchant/platform identity overrides with `product-db`. Startup Flyway V13 adds content revisions and moderation metadata to `product_spu`. Legacy rows use revision 1 and `CLEAR`, without inferring violations from existing unpublishing. V1–V12 remain unchanged; no database, Leaf tag, allocation or initialization script is added. Do not manually fabricate reasons, ownership or applications. Legacy products lacking verifiable publication metadata require trusted operator migration before publication/application/approval.

Before enabling relisting applications or reviews, complete V13, upgrade every product writer, and drain old instances and their in-flight write transactions. Older full and quick edits do not increment content revisions. Never mix old and new product writers or roll back to old product writers while applications remain pending.

Provision merchant/platform `product:spu:status:read` → `GET /mall4cloud_product/m/spu/prod_status` and `product:spu:status` → `PUT` of the same path through trusted RBAC configuration. Separately provision merchant `product:spu:relisting:apply` → `POST /mall4cloud_product/m/spu/relisting_application` and platform `product:spu:relisting:review` → `PUT /mall4cloud_product/platform/spu/relisting_review`. Associate roles/staff independently in each realm. Existing read/edit/delete grants do not grant these permissions; no default accounts/grants are created. Application is merchant-only; review requires explicit `X-Actor-Type: PLATFORM` and real platform Bearer authentication. Keep platform/RBAC/auth reachable with existing secret configuration.

Every successful full/quick save increments content revision; editing pending content makes its application stale. Approval republishing, rejection preserving the violation reason, and saving a new revision before reapplication are user-confirmed supplemental rules. See the [lifecycle contract](../backend/services/product/README.en.md#product-publication-and-violation-re-listing-review-product-db) for revisions, retries and catalog validation. Category unpublishing preserves moderation metadata; category reenabling never republishes products automatically. Search, aggregate SPU prices, orders/payment and frontend remain unfinished.

## SKU reservations

Layer `compose.product.yaml` over `compose.yaml` and deploy product and gateway together. With `product-db` active, Flyway V14 initializes reserved units to zero and creates per-order reservation records. Back up the product database and stop older product writers before upgrading. Older writers do not account for reserved quantities.

Configure the same private `ORDER_SERVICE_TOKEN` for product and order. Use an independent random alphanumeric string of at least 32 characters. Keep it out of Git and separate from login credentials. Unconfigured writes return 503. Order should contact product directly over a protected service network. The gateway strips `X-Order-Service-Token`. Member reads require session verification through user. Expiry runs by default using the database clock and works while order is offline. The order module still needs to call the [reservation API](../backend/services/product/README.en.md#sku-reservations-product-db).

## Member cart foundation

The cart uses `product-db` and Flyway V12 for durable member locks, items and ADD idempotency records. No separate database, Leaf tag or allocation script is needed for internal cart-item IDs. Apply the existing product/catalog overrides and configure product `USER_URL=http://user:9105` in Compose (local default `http://localhost:9105`). User's existing self-profile endpoint verifies member sessions through auth and current active-account state; keep user/auth/database/Redis connectivity and existing shared login-secret configuration available. Product calls the authenticated endpoint with the member's Bearer token rather than reading user's database or trusting member ID headers.

No default cart data are created, and cart snapshots have no product/SKU foreign keys blocking merchant changes. ADD callers must provide a valid `Idempotency-Key`, reuse it only for retries of one request, and use a new key for new additions. See the [cart contract](../backend/services/product/README.en.md#member-cart-foundation-and-sku-original-price-quotes-product-db) for delivery, selection, invalid-item and original-price quote semantics. Cart quotes do not create orders or implement promotions, shipping, points or complete checkout.
