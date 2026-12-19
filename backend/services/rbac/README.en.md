# Roles and permissions (rbac-service)

[简体中文](README.md) | **English**

Roles, menus, routes and button-level permissions. Account profiles belong to their owning services.

- Entry point in IDEA: `com.nwpu.taobay.rbac.RbacApplication`.
- Default port: 9102 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/rbac -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Implemented merchant permission foundation

This follows requirements §3.4.8 and design §§3.4.9, 4.2.1, 5.2, 5.4.2 and 7. Shop-scoped roles grant catalog menus and interface resources to staff. Auth merchant sessions are inspected live through Feign; member tokens cannot authenticate. Permissions are recomputed on every read so revocation takes effect immediately.

The following methods, DTOs, permission codes and deployment configuration are **supplemental contracts**, not verbatim specification details. Prefix: `/mall4cloud_rbac`.

| Method/path | Behavior |
| --- | --- |
| `GET /menu/route` | Flat available menus plus ancestors, ordered by sort and ID; clients may build a parentId tree |
| `GET /menu/list_menu_ids` | Corresponding menu ID strings |
| `GET /menu_permission/list` | Current resources including button code, server path and HTTP method |
| `GET /role/list`, `GET /role?roleId=...` | Current-shop role list or one role |
| `GET /role/page?page=1&size=10` | `{records,total,page,size}`; page≥1, size1–100; out-of-range records are empty |
| `POST /role` | `{name,remark?,menuIds,resourceIds}`; server allocates Leaf `rbac_role` ID and returns `{roleId}`; request roleId/shopId forbidden |
| `PUT /role` | Same fields plus required roleId; omitted remark becomes an empty string |
| `DELETE /role?roleId=...` | Delete an unassigned shop role; assigned roles return409 |

Role reads share `rbac:role:read` bound to canonical `GET /mall4cloud_rbac/role`, including the /list and /page read aliases. Create/update/delete use `rbac:role:create/update/delete`, respectively bound to `POST/PUT/DELETE /mall4cloud_rbac/role`. Code, method and canonical path must all match. Operators cannot delegate unowned menus/resources or modify/delete roles with inaccessible grants. Names are unique within a shop; shop identity comes only from auth. All IDs travel as decimal strings.

`POST /internal/merchant-permissions/check` requires both `X-Login-Service-Token` (at least32 characters) and a valid merchant token in `{token,permissionCode,httpMethod,serverPath}`. It returns `{allowed,identity}`. Matching is exact, without wildcards. Callers supply the matched route template and enforce returned shopId in their data queries rather than trusting request shopId.

`PermissionCatalog` is a trusted Java provisioning seam for menu/resource creation and initial roles. There is no HTTP bootstrap, default superuser or automatic grant. Its caller must authenticate the administrative operator, validate employee/shop ownership and supply Leaf business IDs. `MerchantPermissions.assign` is also an internal integration seam requiring validated employee ownership and `rbac:staff:assign` bound to `PUT /internal/merchant-staff/roles`; that path has no HTTP endpoint. Catalog and role/assignment changes are transactionally audited; shop authorization writes serialize using a shop lock. The auto-increment audit key is technical metadata rather than a business ID.

The default profile connects to no database and retains health checks. Enable `rbac-db` with `RBAC_DB_URL`, `RBAC_DB_USERNAME`, `RBAC_DB_PASSWORD`, `AUTH_URL`, `LOGIN_SERVICE_TOKEN`, `LEAF_URL`, `LEAF_ROLE_KEY` (default rbac_role). Feign connect/read timeouts are2/3 seconds. Auth/Leaf failure returns503 with no fallback ID.

Optional Compose order: `compose.yaml`, `compose.registration.yaml`, `compose.multishop.yaml`, `compose.rbac.yaml`. Fresh MySQL volumes execute `02-create-leaf.sh` then `05-init-rbac-leaf.sh`; before initializing existing volumes or restoring backups, stop role writes (stop RBAC) and stop Leaf to discard its cached segments. Preserve role data and Leaf watermarks together, then explicitly run initialization in that order after restoration. The script raises the role watermark to the greater of its existing value and the maximum stored role ID plus one; it never lowers the watermark or resets account passwords. Restart Leaf after initialization, then start RBAC. Database passwords require at least24 alphanumeric characters. Never delete shared volumes to reinitialize.

Real MySQL tests cover tenant isolation, method/path binding, delegated-grant bounds, audit rollback, immediate revocation, pagination, Leaf failures and string IDs; auth/Leaf use isolated HTTP fixtures. Platform identity and independent internal checks are described below; platform catalog HTTP CRUD, public employee integration and product-write enforcement remain unfinished. This module does not claim completion of the purchase flow.

## Platform authorization foundation (internal checks and trusted Java provisioning)

Based on requirements §3.5.9–12, design §3.5.10–13, platform interface table §4.2.2 and §7. Platform menus/resources/roles/staff assignments use independent `platform_*` tables and Flyway V2, separate from merchant tables and any shopId=0 convention. Feign calls auth's `/internal/platform-sessions/introspect` for live `{staffId,credentialVersion}`. Merchant shopId fields, malformed identity fields and member/merchant tokens cannot become platform identities. Checks reread current assignments rather than retaining revoked grants in session snapshots.

The service-to-service authorization endpoint is `POST /internal/platform-permissions/check`; deletion cleanup is described below. This does not complete all platform management operations in the source tables. String request fields are `{token,permissionCode,httpMethod,serverPath}`; `X-Login-Service-Token` is required. The result is `{allowed,identity}`. Invalid platform sessions return 401, wrong/missing secrets 403, undersized service configuration or dependency outages 503, malformed field types 400. Authenticated callers without a matching resource receive `allowed:false`. Codes/methods/paths match exactly without wildcards. Business services must supply their matched server routes rather than accepting authorization paths selected by clients.

`PlatformPermissionCatalog.createMenu/createResource/provisionRole` are trusted Java seams for catalog and initial-role provisioning, without HTTP bootstrap or a default superuser. Callers must authenticate/authorize the platform operator, verify staff existence through platform-service and supply Leaf-issued business IDs. Operator IDs alone are not authorization. Field/length limits, independent table names and HTTP/DTO/permission codes are supplemental implementation contracts; the source supplies scenarios/paths. Catalog, role and staff-grant writes share a platform lock and transactional auditing; audit failure rolls back writes.

`PlatformPermissions` implements Java-level menu/resource computation, single-role reads, role save/deletion and staff-role replacement. Delegation cannot exceed the actor's menus/resources; editing/deletion cannot remove grants the actor does not own. Resources require their selected menus; assigned roles cannot be deleted. Role resources are `platform:role:read/create/update/delete` for `GET/POST/PUT/DELETE /mall4cloud_rbac/role`. Staff assignment uses `platform:staff:assign` for `PUT /internal/platform-staff/roles`; **this path has no HTTP endpoint yet**. Callers must verify platform staff existence before replacement. Public `/role`, menu and resource controllers still authenticate merchant actors. Platform routing of shared paths and complete CRUD remain pending; an internal check endpoint does not complete platform management.

Reuse `rbac-db`, `AUTH_URL` and the login secret configuration; auth must also reach platform-service. New identities receive no default permissions and require trusted provisioning. Real MySQL/Redis and platform/auth/RBAC services verified platform login, realm isolation, exact authorization, immediate revocation and audit-failure rollback. Public platform business HTTP integration remains subsequent work.

Supplemental deletion contract: `POST /internal/platform-staff/cleanup` accepts positive integer strings `{staffId,operatorId}` under `X-Login-Service-Token`. RBAC calls platform’s `/internal/platform-staff/exists` using `PLATFORM_URL` (default `http://localhost:9112`) and requires a strict boolean indicating absence. An existing profile returns 409; dependency outages or malformed responses return 503. Under the shared global platform permission lock, one transaction inserts the Flyway V3 `platform_staff_tombstone`, deletes staff-role links and records the real deletion operator in the first cleanup audit. Success returns `{"cleaned":true}`; repeated delivery is idempotent. `assign` and trusted `provisionRole` reject tombstoned staff, including concurrent grants serialized through that lock. Cleanup preserves roles themselves; a formerly assigned role becomes deletable only when no assignments remain. Platform’s durable outbox retries RBAC outages, so association removal is eventually consistent rather than a cross-database transaction.

Role save audits record normalized, deduplicated menu/resource ID lists matching persisted grants. Staff-role replacement deduplicates selected IDs and validates both previous and requested roles, loading role existence, menus and resources in batches of at most 500 roles. These checks retain the existing delegation limits and transactional audit boundary; they do not add a public assignment endpoint.

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 49 | List routes available to the signed-in account | `http://localhost:9102/mall4cloud_rbac/menu/route` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 50 | Get menu configuration | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 51 | Save a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 52 | Update a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 53 | Delete a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 54 | List menus and permissions by system type | `http://localhost:9102/mall4cloud_rbac/menu/list_with_permissions` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 55 | List menu IDs visible to the current account | `http://localhost:9102/mall4cloud_rbac/menu/list_menu_ids` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 56 | List menu resources | `http://localhost:9102/mall4cloud_rbac/menu_permission/list_by_menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 57 | Get a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 58 | Save a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 59 | Update a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 60 | Delete a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 61 | Get current permissions down to button level | `http://localhost:9102/mall4cloud_rbac/menu_permission/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 62 | Get current permissions down to button level | `http://localhost:9102/mall4cloud_rbac/menu_permission/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 63 | List roles | `http://localhost:9102/mall4cloud_rbac/role/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 64 | List roles | `http://localhost:9102/mall4cloud_rbac/role/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 65 | Get a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 66 | Save a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 67 | Update a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 68 | Delete a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 72 | List routes available to the signed-in account | `http://localhost:9102/mall4cloud_rbac/menu/route` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 73 | Get menu configuration | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 74 | Save a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 75 | Update a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 76 | Delete a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 77 | List menus and permissions by system type | `http://localhost:9102/mall4cloud_rbac/menu/list_with_permissions` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 78 | List menu IDs visible to the current account | `http://localhost:9102/mall4cloud_rbac/menu/list_menu_ids` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 79 | List menu resources | `http://localhost:9102/mall4cloud_rbac/menu_permission/list_by_menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 80 | Get a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 81 | Save a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 82 | Update a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 83 | Delete a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 84 | Get current permissions down to button level | `http://localhost:9102/mall4cloud_rbac/menu_permission/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 85 | Get current permissions down to button level | `http://localhost:9102/mall4cloud_rbac/menu_permission/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 86 | List roles | `http://localhost:9102/mall4cloud_rbac/role/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 87 | List roles | `http://localhost:9102/mall4cloud_rbac/role/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 88 | Get a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 89 | Save a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 90 | Update a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 91 | Delete a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
