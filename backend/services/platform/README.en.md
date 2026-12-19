# Platform administration (platform-service)

[简体中文](README.md) | **English**

Platform staff accounts and settings. Brands, shops and roles belong to product, multishop and rbac respectively.

- Entry point in IDEA: `com.nwpu.taobay.platform.PlatformApplication`.
- Default port: 9112 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/platform -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Platform staff account foundation (platform-db)

Based on [requirements §3.5.8 (pages 94–96)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=94), [design §3.5.9 (page 77)](../../../docs/网上商城系统--概要设计说明书.pdf#page=77), §5.2/5.4.2 and security design §7. This increment supplies internal account storage, credential/current-version verification and trusted Java provisioning seams. Public staff lists, profile CRUD, account management and self-profile endpoints listed below remain pending. RBAC owns role assignments; creating an account grants no permission.

Source field constraints: nickname and avatar are required; nickname explicitly has no length limit. Employee number identifies staff and phone records contact information; neither is specified as required or restricted to Chinese mobile numbers. Roles support multiple selections. Usernames contain 4–16 letters, digits or underscores and cannot consist entirely of digits. Platform passwords require only **6–16 characters**, without merchant password character restrictions: numeric-only, punctuation and Unicode passwords are accepted. This implementation counts Unicode code points. Status defaults to enabled (1); disabled is 0.

`PlatformAccounts` stores profiles and optional accounts separately. Nicknames use LONGTEXT without an added business length check. Avatars are required TEXT; phone is nullable without a mobile regex. Supplemental contracts: employee number is optional, blank normalizes to null, and nonblank numbers are unique across the platform under the database binary collation, limited to 255 Unicode code points. Usernames are unique and case-sensitive in the independent platform domain. Database types retain their physical capacity limits. The PDFs do not specify these table names, uniqueness scopes, length counting, internal HTTP methods/DTOs/status codes or credential versions.

Trusted Java methods `createStaff/createAccount/updateAccount/deleteStaff` require positive operator/staff IDs. Callers must authenticate the real platform operator, authorize the exact operation through platform RBAC and obtain new staff business IDs from Leaf. `actorId` is audit data, not authorization evidence. Initial provisioning also needs an explicitly trusted process. There is no HTTP bootstrap, default administrator, generated password or self-elevation endpoint. Writes and audits share one MySQL transaction. Audits record operator, target, time, action and content without passwords or hashes. Technical audit UUIDs are separate from Leaf business IDs.

Passwords use independently salted BCrypt hashes. A null password on internal account update retains the hash; an empty password is rejected. Every account save increments positive `credential_version`, invalidating older challenges/sessions through live checks. Disabling/deleting also invalidates them, and deleting a profile cascades its account. After password comparison, current enabled state/version are checked again rather than accepting a stale query snapshot.

| Internal endpoint | Request/result |
|---|---|
| `POST /internal/platform-accounts/verify` | String `{username,password}`; valid returns `{"status":"VALID","identity":{"staffId":"...","credentialVersion":"..."}}`; wrong, missing or disabled accounts return `{"status":"INVALID","identity":null}` |
| `POST /internal/platform-accounts/inspect` | Positive integer strings `{staffId,credentialVersion}`; an existing enabled matching version returns `{"active":true,"identity":{"staffId":"...","credentialVersion":"..."}}`; otherwise `{"active":false,"identity":null}` |
| `POST /internal/platform-staff/exists` | Positive integer string `{staffId}`; returns boolean `{"exists":true}` when the profile exists, including disabled staff, otherwise `{"exists":false}` |

All three require `X-Login-Service-Token` matching `LOGIN_SERVICE_TOKEN` of at least 32 characters. Missing, undersized or incorrect configuration/credentials return 403, malformed fields 400, database outages 503. Successful responses disable caching and never echo credentials. Identity has no `shopId`; merchant/member identities cannot stand in for platform staff. These paths are outside gateway public prefixes and authenticate at the service too; use private networking/TLS between services. Other public management paths are denied by default.

The default profile has no database connection. Enable `SPRING_PROFILES_ACTIVE=platform-db`; set `PLATFORM_DB_URL` (default `jdbc:mysql://localhost:3307/taobay_platform`), `PLATFORM_DB_USERNAME` (default `platform_app`), an independent `PLATFORM_DB_PASSWORD` and `LOGIN_SERVICE_TOKEN` shared with auth. Provision the database and least-privilege account first. Flyway `V1__create_platform_staff_accounts.sql` creates profiles, accounts and audits. See optional [compose.platform.yaml](../../../deploy/compose.platform.yaml) and [deployment instructions](../../../deploy/README.en.md#platform-identity-foundation-optional-override) for existing-volume initialization. Auth checks platform credentials through Feign and performs password-then-slider login; RBAC separately verifies platform permissions. See those service READMEs. Complete public staff management remains a later increment.

Deletion cleanup is a supplemental implementation contract, not an additional PDF endpoint. Flyway `V2__queue_deleted_staff_role_cleanup.sql` creates `platform_staff_cleanup_outbox`. `deleteStaff` queues the deleted staff ID and real operator ID in the same transaction as profile/account deletion and auditing. A separate worker delivers batches of up to 50 to RBAC every 10 seconds; only a strict JSON boolean `cleaned:true` acknowledgement removes the pending row. Outages, malformed/lost responses and restarts retain retryable work. This provides eventual consistency across databases: stale role links may remain until delivery succeeds, while deleted accounts already fail live identity checks. Configure `RBAC_URL` (default `http://localhost:9102`), `platform.staff-cleanup-delay-ms` (default `10000`) and `platform.staff-cleanup-scheduling-enabled` (default `true`); disabling scheduling leaves pending cleanup undelivered. Public staff CRUD remains unfinished.

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 29 | Get configuration | `http://localhost:9112/mall4cloud_platform/sys_config/info/{key}` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 30 | Save configuration | `http://localhost:9112/mall4cloud_platform/sys_config/save` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 31 | Get a platform account | `http://localhost:9112/mall4cloud_platform/sys_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 32 | Add a platform account | `http://localhost:9112/mall4cloud_platform/sys_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 33 | Update a platform account | `http://localhost:9112/mall4cloud_platform/sys_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 34 | Get current platform staff details | `http://localhost:9112/mall4cloud_platform/sys_user/info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 35 | List platform staff | `http://localhost:9112/mall4cloud_platform/sys_user/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 36 | Get platform staff by ID | `http://localhost:9112/mall4cloud_platform/sys_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 37 | Save platform staff details | `http://localhost:9112/mall4cloud_platform/sys_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 38 | Update platform staff details | `http://localhost:9112/mall4cloud_platform/sys_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 39 | Delete platform staff details | `http://localhost:9112/mall4cloud_platform/sys_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
