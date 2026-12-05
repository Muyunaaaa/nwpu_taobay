# Consumer accounts (user-service)

[简体中文](README.md) | **English**

Registration, personal profiles, regions and shipping addresses. Login belongs to auth; points interfaces need further design.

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

The internal `MemberAccounts` component creates accounts and checks passwords. Callers supply unique member IDs; the database does not generate IDs. The registration flow must later integrate the specified Leaf service. Password checks return member IDs without exposing hashes. Passwords must contain 6–20 characters and at least two categories among letters (both cases counted together), digits and symbols. Disabled accounts cannot pass password checks. Callers must validate the SMS code, password confirmation and agreement acceptance before creating an account.

Registration and credential-check HTTP endpoints are not yet implemented. Leaf calls, code consumption, login failure lockouts and tokens remain for subsequent business flows. Where the registration screen description differs from the requirements, current data validation follows requirements §3.3.15. The complete flow still requires verification of all three application interactions and interservice contracts.

`MemberAccountsTests` uses real MySQL to verify migrations, password hashes, independent salts, account status and concurrent phone uniqueness with the existing Testcontainers configuration.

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
