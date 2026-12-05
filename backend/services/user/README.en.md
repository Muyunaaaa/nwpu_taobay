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

Flyway migration `V1__create_member_account.sql` creates the member account table with a member ID, unique phone number, BCrypt password hash, registration channel, enabled status and creation timestamp. A database constraint enforces phone uniqueness, including concurrent creation conflicts.

The internal `MemberAccounts` component creates accounts and checks passwords, returning member IDs without exposing hashes. Creation validates phone numbers and password rules; disabled accounts cannot pass password checks. Callers must validate the SMS code and agreement acceptance before creating an account.

Registration and credential-check HTTP endpoints are not yet implemented. Code consumption, login failure lockouts, tokens and initial membership level/points will be implemented in subsequent business flows.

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
