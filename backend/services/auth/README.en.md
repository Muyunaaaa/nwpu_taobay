# Authentication (auth-service)

[简体中文](README.md) | **English**

Sign-in, sign-out, captcha and token refresh. Roles and consumer registration belong elsewhere.

- Entry point in IDEA: `com.nwpu.taobay.auth.AuthApplication`.
- Default port: 9101 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/auth -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Credential ownership

User owns the member account and password hash. Auth handles verification codes, login and token issuance. At login, auth calls a service-only credential check on user and receives a member ID and verification result; it does not read user tables. During registration, user asks auth to verify and consume a code bound to the phone number and registration purpose.

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 1 | Sign in | `http://localhost:9101/mall4cloud_auth/ua/login` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111) |
| 2 | Sign out | `http://localhost:9101/mall4cloud_auth/ua/login_out` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111) |
| 3 | Refresh the token | `http://localhost:9101/mall4cloud_auth/ua/token/refresh` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111) |

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 1 | Sign in | `http://localhost:9101/mall4cloud_auth/ua/login` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 2 | Sign out | `http://localhost:9101/mall4cloud_auth/ua/login_out` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=90) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 3 | Request a captcha | `http://localhost:9101/mall4cloud_auth/ua/captcha/get` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 4 | Verify a captcha | `http://localhost:9101/mall4cloud_auth/ua/captcha/check` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 1 | Sign in | `http://localhost:9101/mall4cloud_auth/ua/login` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 2 | Sign out | `http://localhost:9101/mall4cloud_auth/ua/login_out` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 3 | Request a captcha | `http://localhost:9101/mall4cloud_auth/ua/captcha/get` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 4 | Verify a captcha | `http://localhost:9101/mall4cloud_auth/ua/captcha/check` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
