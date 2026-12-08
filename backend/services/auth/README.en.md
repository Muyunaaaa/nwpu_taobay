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

### Implemented registration codes (translation of the Chinese README)

Based on [requirements §3.3.15 (pages 40–41)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=40), [design §3.3.15 (pages 53–54)](../../../docs/网上商城系统--概要设计说明书.pdf#page=53) and §5.1/5.4.2, auth manages codes in Redis and calls biz through Feign for SMS delivery.

`POST /mall4cloud_auth/ua/sms/send` accepts `{"phone":"13800000000","purpose":"REGISTER"}` and returns **204 with no body**. Six numeric digits expire 600 seconds after generation. Redis stores only an HMAC digest bound to phone and purpose. Codes become usable only after biz acknowledges delivery; delivery failure returns 503 and discards the code. Responses, logs and DTO string representations do not reveal codes.

`POST /internal/registration-codes/consume` accepts `phone`, `purpose`, `code` and requires `X-Registration-Service-Token`. Success is 204; incorrect, expired or used codes return 400; failed authentication returns 403. This path is outside gateway public prefixes and also authenticates at the service. Redis Lua provides atomic rate limiting and single consumption. Auth never reads user tables.

The 60-second resend interval, maximum 10 sends per phone in a 24-hour window starting at the first send and invalidation after five incorrect guesses are **implementation parameters, not values specified by the PDFs**. Failed sends still count. Production also needs global ingress limits and SMS provider quotas.

Configure `SPRING_DATA_REDIS_HOST`, `SPRING_DATA_REDIS_PORT` (plus deployment-specific password/TLS), `BIZ_URL`, `REGISTRATION_SERVICE_TOKEN` and an independent `REGISTRATION_CODE_SECRET`. Both secrets need at least 32 characters and must stay out of Git. Use private networking/TLS; never distribute service credentials to clients. Feign uses 2-second connect and 3-second read timeouts, no request logging or automatic retries. Missing secrets cause 503; unavailable Redis also fails the production health check.

`RegistrationCodesTests` uses real Redis for expiry, phone/purpose binding, limits, failed guesses, concurrent single consumption and delivery failure. Only tests replace the SMS sender. Redis starts through Testcontainers by default; restricted environments may supply `TAOBAY_TEST_REDIS_HOST/PORT` for a dedicated test instance. Login, lockouts and tokens remain unimplemented.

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
