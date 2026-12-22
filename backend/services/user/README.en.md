# Consumer accounts (user-service)

[简体中文](README.md) | **English**

Registration, personal profiles, regions and shipping addresses. Registration, the member's own basic profile, region queries, address listing and creation are implemented. Individual lookup, editing and deletion ship separately. Login belongs to auth. Points interfaces need further design.

- Entry point in IDEA: `com.nwpu.taobay.user.UserApplication`.
- Default port: 9105 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/user -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Credential ownership

User owns the member account and password hash. Auth handles verification codes, login and token issuance. At login, auth calls a service-only credential check on user and receives a member ID and verification result; it does not read user tables. During registration, user asks auth to verify and consume a code bound to the phone number and registration purpose.

### Implemented account persistence (translation of the Chinese README)

The basis is [requirements §3.3.15 (PDF pages 40–41)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=40) for registration rules, [design §7 (PDF page 116)](../../../docs/网上商城系统--概要设计说明书.pdf#page=116) for BCrypt and [design §5.4.2 (PDF page 110)](../../../docs/网上商城系统--概要设计说明书.pdf#page=110) for the Leaf ID service. Table names, field types and internal Java methods are implementation details, not API contracts defined by the PDFs.

Flyway migrations create the member account table with a member ID, unique phone number, BCrypt password hash, registration channel, enabled status and creation timestamp. Membership starts at ordinary (`ORDINARY`) with zero points. A database constraint enforces phone uniqueness, including concurrent creation conflicts. `V2` preserves the published `V1` migration, adds initial membership information and removes auto-increment IDs, allowing development databases that already applied `V1` to upgrade.

The internal `MemberAccounts` component creates accounts and checks passwords. Callers supply unique member IDs; the database does not generate IDs. The registration flow calls the specified Leaf service through Feign. Password checks return member IDs without exposing hashes. Passwords must contain 6–20 characters and at least two categories among letters (both cases counted together), digits and symbols. Disabled accounts cannot pass password checks. Callers must validate the SMS code, password confirmation and agreement acceptance before creating an account.

The registration HTTP endpoint, Leaf calls and code consumption are described below. The credential-check HTTP endpoint is described below; auth implements login lockouts and tokens. Where the registration screen description differs from the requirements, validation follows requirements §3.3.15.

`MemberAccountsTests` uses real MySQL to verify migrations, password hashes, independent salts, account status and concurrent phone uniqueness with the existing Testcontainers configuration.

### Registration endpoint and external dependencies (translation)

`POST /mall4cloud_user/ua/user/register` accepts `phone`, `password`, `confirmPassword`, `code`, `agreementsAccepted`. Acceptance covers the registration agreement, privacy policy and membership terms together. Format, password confirmation, agreement and duplicate-phone checks precede the Feign call consuming the auth `REGISTER` code. User then allocates a Leaf segment ID and saves the account. Passwords must differ from the account. The server infers `MOBILE` or `WEB` from User-Agent; this is neither a client-supplied business field nor an authorization signal.

Success returns **201**, for example `{"memberId":"9007199254740993","nextAction":"LOGIN"}`. String IDs preserve JavaScript precision. Passwords, codes and login tokens are never returned. The client should navigate to login as required. Validation fails with 400, registered phones with 409, database/dependency failures with 503; errors use Problem Detail. Database uniqueness handles concurrent registration conflicts.

Configure `AUTH_URL`, `LEAF_URL`, `LEAF_MEMBER_KEY` and a `REGISTRATION_SERVICE_TOKEN` of at least 32 characters shared with auth and biz. The Leaf client uses [Meituan Leaf's native API](https://github.com/Meituan-Dianping/Leaf/blob/master/leaf-server/src/main/java/com/sankuai/inf/leaf/server/controller/LeafController.java), `GET /api/segment/get/{key}`, and accepts only positive integer IDs. Deploy real Leaf and configure its segment key. There is no random/local or auto-increment fallback. Feign connect/read timeouts are 2/3 seconds, with no automatic retries or request logging.

Code consumption and MySQL insertion are not a distributed transaction. If Leaf or MySQL fails after consumption, the code stays consumed and the user must request another. Used codes are never restored for retries. Phone uniqueness is checked before auth and enforced again by the database. HTTP methods, DTOs, error statuses, channel inference and retry behavior are supplemental implementation contracts, not details specified by the PDFs. The full flow follows requirements §3.3.15 while retaining the simplified design screen's original text for comparison.

`RegistrationTests` uses real MySQL and HTTP test doubles for Feign contracts, large Leaf IDs, initial membership information, validation order, duplicates and dependency failures. A real SMS provider and frontend navigation remain pending; auth implements password login. The [optional registration deployment](../../../deploy/README.en.md) supplies Redis/Leaf and service environment variables. The complete flow remains unavailable until the SMS provider and frontend are integrated. The base container database fix is tracked separately in PR #8.

### Internal login credentials (translation of the Chinese README)

`POST /internal/member-credentials/verify` is for auth only and requires `X-Login-Service-Token` matching an independent `LOGIN_SERVICE_TOKEN` of at least 32 characters. It verifies BCrypt and active status, returning `VALID`/`INVALID`/`UNREGISTERED` with the active member ID, level and points, never the hash. The gateway does not route this internal path. Auth owns locking, sessions and auditing. See [auth contracts](../auth/README.en.md).

### Shopper authentication and own member profile (translation of the Chinese README)

Based on [the member-detail interface in design §4.1.1 (page 90)](../../../docs/网上商城系统--概要设计说明书.pdf#page=90), service calls in §5.2 and [token/data-access boundaries in §7 (page 116)](../../../docs/网上商城系统--概要设计说明书.pdf#page=116), user uses Spring Security and Feign to verify sessions with auth. Every request rechecks the token and current local account status without caching results, reading auth tables or directly accessing its Redis.

`GET /mall4cloud_user/a/user/ma/user_detail_info` requires `Authorization: Bearer <token>`. It returns only the caller's `memberId`, `phone`, `membershipLevel`, `points`, `createdAt` (ISO 8601 UTC). IDs and points are strings. Identity comes from the verified session; external `X-Member-Id`/`X-User-Id` headers are ignored. No query parameters are accepted: selectors such as `memberId` or `userId` return 400. The database query restricts rows to the verified member ID and `ACTIVE` status, returns current data and never returns password hashes. Responses disable caching.

The original table spells the path `/mall4cloud_user/a/user//ma/user_detail_info`; that spelling is preserved in the source records below. The implementation uses the normalized single-slash path above without relaxing Spring Security's path firewall. HTTP method and response fields are supplemental implementation contracts. The current schema has no avatar, nickname or entitlement model, so this endpoint exposes existing basic member data only. Profile editing and the complete personal center remain pending.

| Path | Current access rule |
|---|---|
| `GET /actuator/health`, `POST /mall4cloud_user/ua/user/register` | No login required; registration retains its validation, agreement and code checks |
| `GET /mall4cloud_user/area/list`, `GET /mall4cloud_user/area/list_by_pid` | Public read-only lists of all areas or direct children |
| `POST /internal/member-credentials/verify` | Existing service-secret check; never routed by the gateway |
| `/mall4cloud_user/a/**`, `/mall4cloud_user/user_addr` and descendants | Require a verified shopper session for the member's profile and shipping addresses |
| All other paths, including merchant `/m/**` and platform `/p/**` | Denied by default; shopper tokens confer no merchant/platform permissions |

Missing, forged, expired, rotated or logged-out tokens return 401, as do disabled or deleted accounts. Valid shoppers accessing unauthorized paths receive 403. Auth, Redis, service-authentication configuration or member-database failures return 503 without bypassing validation. `AUTH_URL` defaults to `http://localhost:9101`. `LOGIN_SERVICE_TOKEN` reuses the existing independent auth/user login secret of at least 32 characters. Feign uses 2/3-second connect/read timeouts without retries or request-body logging. Direct user requests enforce the same rules; the gateway continues to route requests.

This increment establishes ownership for shopper self data, not complete RBAC, button permissions or authorization across other services. `MemberAuthorizationTests` uses real MySQL and an auth HTTP fixture for two-member isolation, identity-header forgery, disabled/deleted accounts, default denial and dependency failures. See [project tests](../../../tests/README.en.md) for real auth/user/gateway verification.

### Create a shipping address (#50, translation of the Chinese README)

`POST /mall4cloud_user/user_addr` uses the verified member session above. No query parameters are allowed. Send exactly four string fields as `application/json`:

```json
{"recipient":"王小明","phone":"13800000001","districtId":"610116","detail":"测试路一号"}
```

- Recipient and detail allow up to 64 and 255 Unicode code points respectively after trimming. Blank text, control characters and line breaks are rejected. The phone contains 7–15 digits with an optional leading `+`. Use a six-digit district code from #47. The body cannot specify a province, city or member.
- Success returns 201 and `{"addressId":"1000001"}` without caching. Invalid parameters or duplicate fields return 400, bodies over 8 KiB return 413, and unknown, non-district or unavailable paths return 422. Allocation and write failures return 503. Requests are not deduplicated; check #48 before retrying a lost response.
- Uses V11 and `LEAF_URL` with the independent `member_address` segment. Follow the [deployment guide](../../../deploy/README.en.md) for existing volumes. The database hierarchy is checked before allocation and again on insert. Method, fields and response codes supplement the interface table.

### Member shipping address list (#48, translation of the Chinese README)

`GET /mall4cloud_user/user_addr/list` uses the verified member session above. It filters by the authenticated member ID, ignores external identity headers and rejects any query parameters with 400. It returns an array in descending numeric address ID order, or `[]` for an empty list. Responses prohibit caching. Database read failures return 503.

- Each entry contains the strings `addressId`, `recipient`, `phone`, `detail`, `provinceId`, `provinceName`, `cityId`, `cityName`, `districtId`, `districtName` and the boolean `supported`.
- [V11](src/main/resources/db/migration/V11__create_member_address.sql) creates an empty `member_address` table referencing the member and the internal key of a level-three area. The query follows parent links to return current names and six-digit area codes. Saved addresses remain visible with `supported=false` if any level is disabled or unsupported, so the member can choose a different area.
- [Design page 46](../../../docs/网上商城系统--概要设计说明书.pdf#page=46) calls for displaying the recipient, phone and shipping address. [Requirements §3.3.9](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=28) uses the shipping address ID. The HTTP method, fields and order are supplemental implementation choices.

### Region queries (translation of the Chinese README)

Shopper endpoints #46 and #47 accept anonymous GET requests. Successful responses are arrays sorted by ascending area code. Both `id` and `pid` are strings.

- `GET /mall4cloud_user/area/list` returns all visible areas and accepts no parameters.
- `GET /mall4cloud_user/area/list_by_pid?pid=0` returns provinces. A six-digit code starting with a nonzero digit selects direct children. For example, the Xi'an entry for `pid=610000` is `{"id":"610100","pid":"610000","name":"西安市","supported":true}`.
- Taiwan remains visible as `{"id":"710000","pid":"0","name":"台湾省","supported":false,"message":"暂不支持"}`. On `supported=false`, show `message`, stop the picker and prevent use as a shipping address. A direct request for `pid=710000` returns HTTP 422 with `code=AREA_UNSUPPORTED` and `detail=暂不支持`.
- Supported leaves, hidden and unknown codes return `[]`. Missing, repeated or invalid `pid` and extra parameters on either endpoint return 400. A database outage during cache loading returns 503.

#### Maintaining area data

Flyway [V3](src/main/resources/db/migration/V3__create_area.sql) creates the MySQL `area` table. [V4](src/main/resources/db/migration/V4__seed_area.sql) seeds 3,468 rows from [@vant/area-data 2.2.0](src/main/resources/areas/LICENSE.txt), excluding descendants of Taiwan. This shipping address dataset has no live connection to official administrative registries.

[V5](src/main/resources/db/migration/V5__enforce_exact_area_status.sql) removes and rejects trailing spaces in status values. Based on the [2023 Ministry of Civil Affairs codes](https://www.mca.gov.cn/mzsj/xzqh/2023/202301xzqh.html) and [Zhongshan township directory](https://www.zs.gov.cn/links/zjjg.html), [V6](src/main/resources/db/migration/V6__update_shipping_areas.sql) disables Gangzha, Meilie, Changdao and Dongsheng and renames Minzhong and Nanlang to subdistricts. Zhongshan retains the storefront's six-digit IDs.

[V7](src/main/resources/db/migration/V7__deduplicate_zones_and_update_jiayuguan.sql) retires nine duplicate zone aliases across Qinhuangdao, Changchun, Suzhou, Hefei, Weihai and Zhengzhou, retaining each full name or corresponding district. Following [Jiayuguan’s directory](https://www.jyg.gov.cn/zfxxgk/bmjdxzptlj/index.html), it keeps three towns, retires three former districts and a placeholder, and assigns storefront IDs `620296` and `620297` to Xiongguan and Gangcheng subdistricts.

[V8](src/main/resources/db/migration/V8__retire_duplicate_zone_aliases.sql) retires eight duplicate aliases in Langfang, Huai’an, Yangzhou, Suzhou (Anhui), Jinan, Yantai, Jining and Zhoukou. [Zhoukou Lingang Development Zone](https://zklgkfq.zhoukou.gov.cn/) retains storefront ID `411671`.

[V9](src/main/resources/db/migration/V9__require_visible_area_names.sql) requires at least one character outside whitespace, control and format characters. On upgrade, rows that fail this check retain their IDs and codes and receive the name `待核实-<area_code>`. All rows with the `待核实-` prefix are disabled, hiding their descendants too. Verify and correct the name before making the row visible again.

[V10](src/main/resources/db/migration/V10__add_cenling_and_caohu.sql) adds [Cenling County](https://www.xinjiang.gov.cn/xinjiang/tzgg/202603/285e5d25b8ad4eae8df6b0f0efe847f6.shtml) (653132) under Kashgar and [Caohu City](https://www.xinjiang.gov.cn/xinjiang/tzgg/202604/3691350b13064945947d8f78933ccb3e.shtml) (659013) under Xinjiang’s directly administered county-level divisions, following the 2026 regional announcements. The default list has 3,447 visible rows, including the unsupported Taiwan entry.

- Internal keys `id` and `parent_id` define relationships. Public `id` is the `area_code`, and `pid` is the parent's `area_code`. Provincial rows have a NULL parent. Parents must be exactly one level above their children.
- Apply changes in a new migration or controlled database transaction. Insert parents first and check codes and sibling names before committing. Preserve old keys and codes. Use `DISABLED` to hide a row or `UNSUPPORTED` to keep it visible with a message. Both hide all descendants. Verify and complete the child data before restoring `ACTIVE`.
- Both endpoints share a local cache per instance. The first request and the next request after expiry read MySQL. The default lifetime is five minutes. Set `AREA_CACHE_TTL` to an ISO 8601 duration such as `PT1M`, or `PT0S` to disable caching successful results.
- One request refreshes the cache while others wait up to one second. The refresh sets a two-second SQL timeout and limits each network read to four seconds, restoring the connection setting afterwards. These limits apply separately, so the entire request can take longer. Wait timeouts and database failures return 503 without serving expired data. After a database failure, requests return 503 immediately for five seconds. The next request then retries.

With Docker running, use `.\backend\mvnw.cmd -f backend/pom.xml -pl services/user -am verify` from the repository root to check migrations, queries, status and caching against isolated MySQL 8.4.

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 46 | List provinces, cities and districts | `http://localhost:9105/mall4cloud_user/area/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=89) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 47 | List regions by parent ID | `http://localhost:9105/mall4cloud_user/area/list_by_pid` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=89) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 48 | List shipping addresses | `http://localhost:9105/mall4cloud_user/user_addr/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 49 | Get a shipping address | `http://localhost:9105/mall4cloud_user/user_addr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 50 | Save a shipping address | `http://localhost:9105/mall4cloud_user/user_addr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 51 | Update a shipping address | `http://localhost:9105/mall4cloud_user/user_addr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 52 | Delete a shipping address | `http://localhost:9105/mall4cloud_user/user_addr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 53 | Get avatar and nickname | `http://localhost:9105/mall4cloud_user/a/user/simple_info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 54 | Get user details | `http://localhost:9105/mall4cloud_user/a/user//ma/user_detail_info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 55 | Update user details | `http://localhost:9105/mall4cloud_user/a/user//ma/update_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 56 | Register a consumer | `http://localhost:9105/mall4cloud_user/ua/user/register` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 70 | List users | `http://localhost:9105/mall4cloud_user/m/user/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 71 | Get a user record | `http://localhost:9105/mall4cloud_user/m/user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 72 | Update a user record | `http://localhost:9105/mall4cloud_user/m/user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
