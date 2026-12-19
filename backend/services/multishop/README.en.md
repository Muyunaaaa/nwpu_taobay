# Shops and merchandising (multishop-service)

[简体中文](README.md) | **English**

Shop onboarding, shop staff, featured searches and carousel images. Search queries belong to search.

- Entry point in IDEA: `com.nwpu.taobay.multishop.MultishopApplication`.
- Default port: 9103 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/multishop -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Shop staff account foundation (shop-db)

Based on [requirements §3.4.9 (pages 69–71)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=69), [design §3.4.10 (page 67)](../../../docs/网上商城系统--概要设计说明书.pdf#page=67), §5.2/5.4.2 and §7. This module persists staff identity for merchant authentication and product management. Auth now supports merchant password-then-slider login; complete staff management remains pending.

- Staff profiles and optional login accounts use separate tables. Profiles hold nickname, avatar, employee number, phone and shop ID. Employee numbers are unique within a shop. Callers supply positive shop and staff IDs; staff business IDs must come from Leaf rather than database auto-increment or random IDs.
- Both merchant usernames and passwords follow the original rules: 4–16 ASCII letters, digits or underscores, not digits alone. Status is 1 (enabled, database default) or 0 (disabled). Disabled accounts cannot pass verification. Passwords use independently salted BCrypt hashes. A null password on update preserves the hash; an empty string is rejected. Platform password rules differ and must not reuse this model.
- Every internal `ShopAccounts` write requires actor, shop and staff IDs. Account creation/update and staff deletion locate the target by both shop and staff ID. Writes and audit records share a MySQL transaction and roll back together. Audits record actor, target, time, action and account name/status without passwords or hashes. UUIDs identify technical audit records separately from Leaf business IDs.
- `POST /internal/shop-credentials/verify` accepts `username` and `password`, guarded by `X-Login-Service-Token` matching `LOGIN_SERVICE_TOKEN` (at least 32 characters). Valid credentials return `{"status":"VALID","identity":{"staffId":"...","shopId":"...","credentialVersion":"..."}}`; wrong, missing or disabled accounts return `{"status":"INVALID","identity":null}`. Identity comes from the database, never client shop IDs, identity headers or member tokens. IDs and credential versions are strings and responses prohibit caching. Missing/wrong service credentials return 403, malformed account fields 400, and database failures 503. The gateway does not route this internal path; use private networking/TLS.

- `POST /internal/shop-accounts/inspect` accepts string `staffId`, `shopId` and `credentialVersion`, authenticated with the same service secret. An existing enabled account with matching shop and version returns `{"active":true,"identity":{"staffId":"...","shopId":"...","credentialVersion":"..."}}`; otherwise it returns `{"active":false,"identity":null}`. Non-string or non-positive integer IDs/versions return 400, failed service authentication 403, database outages 503. Responses prohibit caching. Auth calls it before/after the slider and on every merchant session request; client identity headers or a session snapshot cannot replace current account checks.
- Flyway `V2__version_shop_credentials.sql` adds positive `credential_version` values to existing accounts, preserving published V1. Every account save advances the version, including unchanged saves and saves retaining the password. Previous challenges/sessions then fail validation; disabling/deleting accounts also invalidates them. This supplemental invalidation mechanism grants no business permissions. Shop operational enabled-state modeling remains pending.

Supplemental implementation contracts, not individually specified by the PDFs: merchant usernames are unique and case-sensitive within the merchant account domain so username-only login resolves one shop identity; employee numbers have a database limit of 255 characters. Internal HTTP methods, DTOs, status codes, schema and audit technical IDs are also implementation contracts. Database constraints protect employee-number uniqueness; the internal component validates required fields and formats.

Default configuration retains the service skeleton without a database connection. The `shop-db` profile enables the independent `taobay_multishop` database and Flyway V1/V2. For the [Compose override](../../../deploy/compose.multishop.yaml), add an independent alphanumeric `MULTISHOP_DB_PASSWORD` of at least 24 characters and an independent `LOGIN_SERVICE_TOKEN` of at least 32 characters (shared with auth) to local `deploy/.env`. From the repository root:

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/multishop -am package
$composeArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.multishop.yaml')
docker compose @composeArgs up -d --wait mysql
docker compose @composeArgs exec -T mysql bash /docker-entrypoint-initdb.d/03-create-multishop.sh
docker compose @composeArgs up -d --build multishop
```

Initialization is repeatable and preserves existing passwords/data; it creates no default administrator or staff. For direct startup, configure `SPRING_PROFILES_ACTIVE=shop-db`, `MULTISHOP_DB_URL/USERNAME/PASSWORD` and `LOGIN_SERVICE_TOKEN`. The test context pins an isolated Testcontainers MySQL datasource rather than inheriting external database environment variables. Tests cover shop boundaries, account rules, Unicode employee numbers, unchanged saves, password changes, disabled/deleted accounts, uniqueness, atomic audits and internal endpoint authentication.

Auth now integrates merchant credential checks through Feign, password-then-slider verification required by the design and separate merchant sessions; see [authentication](../auth/README.en.md#merchant-password-then-slider-login). Full login deployment combines the registration and multishop overrides; see [deployment](../../../deploy/README.en.md#merchant-login-optional-override). The commands in this section start account persistence only. `ShopAccounts` is not an authorization service: callers must first verify permissions, shop ownership and roles. Shop enabled status and role assignments still require the shop/RBAC models. Only health checks and service-secret-protected internal credential/state checks are exposed; other HTTP paths are denied by default. External staff creation/update and product writes remain pending.

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 6 | List popular search terms | `http://localhost:9103/mall4cloud_multishop/ua/app/hot_search/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111) |
| 7 | List carousel images | `http://localhost:9103/mall4cloud_multishop/ua/index_img/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 8 | Get my shop details | `http://localhost:9103/mall4cloud_multishop/my_shop_detail` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 9 | Create a shop | `http://localhost:9103/mall4cloud_multishop/create` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 10 | Check for duplicate shop names | `http://localhost:9103/mall4cloud_multishop/ua/shop_detail/check_shop_name` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 11 | Get shop header details | `http://localhost:9103/mall4cloud_multishop/ua/shop_detail/head_info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 14 | List carousel images | `http://localhost:9103/mall4cloud_multishop/admin/index_img/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 15 | Get a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 16 | Save a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 17 | Update a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 18 | Delete a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 19 | Get current shop staff details | `http://localhost:9103/mall4cloud_multishop/m/shop_user/info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 20 | List shop staff | `http://localhost:9103/mall4cloud_multishop/m/shop_user/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 21 | Save shop staff details | `http://localhost:9103/mall4cloud_multishop/m/shop_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 22 | Update shop staff details | `http://localhost:9103/mall4cloud_multishop/m/shop_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 23 | Delete a shop staff member | `http://localhost:9103/mall4cloud_multishop/m/shop_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 24 | Get a shop staff account | `http://localhost:9103/mall4cloud_multishop/shop_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 25 | Add a shop staff account | `http://localhost:9103/mall4cloud_multishop/shop_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 26 | Update a shop staff account | `http://localhost:9103/mall4cloud_multishop/shop_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 14 | Page through popular search terms | `http://localhost:9103//mall4cloud_multishop/admin/hot_search/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 15 | Get a popular search term | `http://localhost:9103//mall4cloud_multishop/admin/hot_search` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 16 | Add a popular search term | `http://localhost:9103//mall4cloud_multishop/admin/hot_search` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 17 | Update a popular search term | `http://localhost:9103//mall4cloud_multishop/admin/hot_search` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 18 | Delete a popular search term | `http://localhost:9103//mall4cloud_multishop/admin/hot_search` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 19 | List carousel images | `http://localhost:9103/mall4cloud_multishop/admin/index_img/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 20 | Get a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 21 | Save a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 22 | Update a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 23 | Delete a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 24 | List shops | `http://localhost:9103/mall4cloud_multishop/platform/shop_detail/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 25 | Get shop details | `ttp://localhost:9103/mall4cloud_multishop/platform/shop_detail/info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 26 | Create a shop | `ttp://localhost:9103/mall4cloud_multishop/platform/shop_detail/create_shop` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 27 | Update a shop | `http://localhost:9103/mall4cloud_multishop/platform/shop_detail/update_shop` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 28 | Reset a shop password | `http://localhost:9103/mall4cloud_multishop/platform/shop_detail/reset_shop_password` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
