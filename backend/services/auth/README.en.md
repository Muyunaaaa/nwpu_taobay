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

`RegistrationCodesTests` uses real Redis for expiry, phone/purpose binding, limits, failed guesses, concurrent single consumption and delivery failure. Only tests replace the SMS sender. Redis starts through Testcontainers by default; restricted environments may supply `TAOBAY_TEST_REDIS_HOST/PORT` for a dedicated test instance. Password-login tests are described below.

### Implemented shopper password login (translation of the Chinese README)

Based on [requirements §3.3.16 (page 42 onward)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=42), the [password-login alternative in design §3.3.15 (pages 53–54)](../../../docs/网上商城系统--概要设计说明书.pdf#page=53), interface table §4.1.1 and security design §7. Auth calls user through Feign; user verifies BCrypt and returns the active member ID, level and points. Auth never reads user tables.

| Method and path | Request/result |
|---|---|
| `POST /mall4cloud_auth/ua/login` | `{"phone":"13800000000","password":"Example123!"}`; 200 returns `accessToken`, `tokenType: "Bearer"`, `expiresIn` in seconds and `session` |
| `GET /mall4cloud_auth/a/session` | Requires `Authorization: Bearer <token>`; returns the session snapshot |
| `POST /mall4cloud_auth/ua/token/refresh` | Requires the current Bearer; returns a replacement and immediately invalidates the old token |
| `POST /mall4cloud_auth/ua/login_out` | Requires the current Bearer; revokes that session and returns 204 |

`session` contains `member: {memberId, membershipLevel, points}`, `loginTime` (Unix seconds) and `channel` (`MOBILE`/`WEB` inferred from User-Agent). IDs and points are strings. Invalid input returns 400; incorrect passwords and unregistered accounts return 401 (with an explicit unregistered message); the fifth consecutive failure and subsequent attempts during lockout return 423; an ongoing check for the same phone returns 429; dependency failures return 503. A valid password clears consecutive failures; service outages do not count. Lockout lasts 900 seconds from the fifth failure and rejects correct passwords too. This follows the explicit requirement of five consecutive failures and a 15-minute lockout, without adding the 10-minute counting window illustrated in design §7.

The PDFs prescribe neither token format nor lifetime. The supplemental contract uses random Redis session tokens, valid for 15 minutes and refreshable up to 24 hours after initial login. Redis stores only SHA-256 token digests and session metadata. Atomic Lua rotation gives concurrent refreshes one winner. Spring Security validates these protected endpoints and responses disable caching. User now validates sessions for shopper self-profile access. Authorization in other services, entitlement state, contextual frontend navigation, SMS login and the agreement-selection page remain pending; the entire login scenario is not yet accepted. Merchant/platform login and graphical captchas also remain pending.

Auth adds Flyway `V1__create_member_login_audit.sql`. After credential verification it records time, connection-peer IP, device and channel before issuing a token; failed auditing prevents issuance. There is no transaction across MySQL and Redis: a later session-storage failure leaves a credential-verification audit record. Arbitrary `X-Forwarded-For` headers are ignored. Requests through the gateway currently record its address; a trusted proxy chain for original client IPs remains pending.

Configure an independent shared auth/user `LOGIN_SERVICE_TOKEN` of at least 32 characters, distinct from registration secrets. User's `POST /internal/member-credentials/verify` requires `X-Login-Service-Token` and sits outside public gateway prefixes. `USER_URL` defaults to `http://localhost:9105`; the Compose override supplies the container address. Missing configuration returns 503 for login. Redis connect/command timeouts are 2/3 seconds; storage failures return 503 and cannot authenticate.

`LoginFlowTests` uses real MySQL/Redis and a credential HTTP fixture for locking, reset, dependency errors, lease fencing, failed auditing, expiry, concurrent refresh and logout. `CredentialEndpointTests` checks real BCrypt and disabled accounts. See [project tests](../../../tests/README.en.md) for deployed-service verification.

### Internal session inspection for user (translation of the Chinese README)

`POST /internal/member-sessions/introspect` accepts `{"token":"<member token>"}` and requires `X-Login-Service-Token` matching the independent login service secret. It sits outside public gateway prefixes and authenticates callers itself. Valid sessions return 200 `{"active":true,"memberId":"..."}`. Expired, revoked, rotated or malformed tokens return 200 `{"active":false,"memberId":null}`. Missing/incorrect service configuration or credentials return 403; Redis failure returns 503. Responses disable caching and never echo tokens. Tokens are not logged, and DTO string representations are redacted.

This supplements the existing Redis session contract; it is not a general OAuth authorization server or complete RFC 7662 endpoint. User calls it through Feign, then checks current local account status and ownership. Auth does not distribute Redis credentials and user does not read session tables across databases. Inspection shares the same Redis state as refresh, logout and expiry, without an authentication-result cache. Tests cover real Redis expiry, rotation, logout, service authentication and storage failure.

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
