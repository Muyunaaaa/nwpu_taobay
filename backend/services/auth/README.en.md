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

The PDFs prescribe neither token format nor lifetime. The supplemental contract uses random Redis session tokens, valid for 15 minutes and refreshable up to 24 hours after initial login. Redis stores only SHA-256 token digests and session metadata. Atomic Lua rotation gives concurrent refreshes one winner. Spring Security validates these protected endpoints and responses disable caching. User now validates sessions for shopper self-profile access. Authorization in other services, entitlement state, contextual frontend navigation, SMS login and the agreement-selection page remain pending; the entire login scenario is not yet accepted. Merchant password-then-slider login is described below; platform password-then-slider login is also described below.

Auth adds Flyway `V1__create_member_login_audit.sql`. After credential verification it records time, connection-peer IP, device and channel before issuing a token; failed auditing prevents issuance. There is no transaction across MySQL and Redis: a later session-storage failure leaves a credential-verification audit record. Arbitrary `X-Forwarded-For` headers are ignored. Requests through the gateway currently record its address; a trusted proxy chain for original client IPs remains pending.

Configure an independent shared auth/user `LOGIN_SERVICE_TOKEN` of at least 32 characters, distinct from registration secrets. User's `POST /internal/member-credentials/verify` requires `X-Login-Service-Token` and sits outside public gateway prefixes. `USER_URL` defaults to `http://localhost:9105`; the Compose override supplies the container address. Missing configuration returns 503 for login. Redis connect/command timeouts are 2/3 seconds; storage failures return 503 and cannot authenticate.

`LoginFlowTests` uses real MySQL/Redis and a credential HTTP fixture for locking, reset, dependency errors, lease fencing, failed auditing, expiry, concurrent refresh and logout. `CredentialEndpointTests` checks real BCrypt and disabled accounts. See [project tests](../../../tests/README.en.md) for deployed-service verification.

### Internal session inspection for user (translation of the Chinese README)

`POST /internal/member-sessions/introspect` accepts `{"token":"<member token>"}` and requires `X-Login-Service-Token` matching the independent login service secret. It sits outside public gateway prefixes and authenticates callers itself. Valid sessions return 200 `{"active":true,"memberId":"..."}`. Expired, revoked, rotated or malformed tokens return 200 `{"active":false,"memberId":null}`. Missing/incorrect service configuration or credentials return 403; Redis failure returns 503. Responses disable caching and never echo tokens. Tokens are not logged, and DTO string representations are redacted.

This supplements the existing Redis session contract; it is not a general OAuth authorization server or complete RFC 7662 endpoint. User calls it through Feign, then checks current local account status and ownership. Auth does not distribute Redis credentials and user does not read session tables across databases. Inspection shares the same Redis state as refresh, logout and expiry, without an authentication-result cache. Tests cover real Redis expiry, rotation, logout, service authentication and storage failure.

### Merchant password-then-slider login

Based on [design §3.4.1 (page 58)](../../../docs/网上商城系统--概要设计说明书.pdf#page=58), which requires username/password verification before the slider, interface table §4.2.1, §5.2/5.4.2 and §7, and the merchant account rules in [requirements §3.4.9 (pages 69–71)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=69). Multishop owns and verifies merchant credentials. Auth calls it through Feign without reading shop tables. Existing shopper requests need no added field; merchants explicitly select a separate account domain.

| Method and path | Request/result |
|---|---|
| `POST /mall4cloud_auth/ua/login` | `{"actorType":"MERCHANT","username":"shop_user","password":"Example_123"}`; a valid password returns only `actorType: "MERCHANT"`, `nextAction: "SLIDER"`, a single-use `loginTicket` and `expiresIn: 120`, without an access token |
| `POST /mall4cloud_auth/ua/captcha/get` | `{"loginTicket":"..."}`; consumes the ticket and returns `verificationTicket`, remaining `expiresIn` and Tianai `captcha` image data |
| `POST /mall4cloud_auth/ua/captcha/check` | `{"verificationTicket":"...","track":{...}}`; `track` uses Tianai `ImageCaptchaTrack` image dimensions, start/end times and drag trajectory fields; only successful verification issues a Bearer token |
| `GET /mall4cloud_auth/a/session` | A merchant Bearer returns `{"actorType":"MERCHANT","staffId":"...","shopId":"...","loginTime":...}` |
| `POST /mall4cloud_auth/ua/token/refresh` / `POST /mall4cloud_auth/ua/login_out` | A merchant Bearer rotates the token or revokes this session; rotation immediately invalidates the old token, and logout returns 204 |

Both ticket stages share a **120-second total deadline** after password acceptance; requesting an image does not extend it. Each stage is consumed atomically once. Used, incorrect or expired tickets return 401; image retrieval or verification failure after ticket consumption requires password authentication again. String JSON fields are strict. Mixing `phone` into merchant requests or `username` into shopper requests, unsupported actor types and invalid tracks return 400. Merchant identity contains string `staffId`, `shopId` and `credentialVersion`. Before image generation, after slider success and on every merchant session check, Feign calls multishop to confirm account existence, enabled state, shop ownership and version. Every account save advances the version; disabling, deleting or changing its version invalidates previous challenges/sessions. Shop operational enabled-state modeling remains pending; these checks do not claim to validate it.

Merchant failures use a separate Redis namespace: the fifth failure within a 10-minute window starting with the first failure freezes the account for 15 minutes; each same-account verification lease lasts 15 seconds. A valid password clears failures; dependency outages do not count. The fifth failure and frozen attempts return 423, concurrent verification 429. Design §7 illustrates five failures within ten minutes and temporary freezing; the 15-minute freeze, 15-second lease, ticket deadline and single-use contracts are supplemental implementation parameters. They do not replace the shopper consecutive-failure rule without a counting window.

Tianai Captcha **1.5.6** performs real image generation and matching, backed by Redis cache across auth nodes rather than local memory. There is no production bypass setting. Configure comma-separated `classpath:` / `file:` backgrounds through `merchant.captcha.background-resources` (`MERCHANT_CAPTCHA_BACKGROUND_RESOURCES`); the default uses dependency-bundled artwork. File paths must be readable inside the container. The frontend slider component and login navigation pages remain pending.

Shopper and merchant sessions share the atomic `OpaqueSessions` storage mechanism with isolated Redis namespaces. Existing member token format, keys, refresh and logout contracts are preserved. Merchant tokens also last 15 minutes and can refresh up to 24 hours after initial login. `ROLE_MERCHANT` identifies an actor only; it **does not grant product, staff or button permissions**. Business endpoints still need RBAC and shop data isolation.

Auth adds Flyway `V2__create_merchant_login_audit.sql`. After successful slider and live account validation, it records staff, shop, credential version, time, connection-peer IP and device before token issuance. Audit failure prevents issuance. V1 is unchanged. Dependency failures return 503 and cannot authenticate. The same MySQL/Redis transaction limitation and trusted-proxy IP limitation as shopper login apply.

`POST /internal/merchant-sessions/introspect` accepts `{"token":"<merchant token>"}` and requires `X-Login-Service-Token`. An active result is `{"active":true,"identity":{"staffId":"...","shopId":"...","credentialVersion":"..."}}`; invalid sessions return `{"active":false,"identity":null}`. Member tokens are not accepted. Non-string tokens return 400, missing/wrong secrets 403, dependency outages 503. This path is outside gateway public prefixes, disables caching and does not share Redis credentials with business services.

Configure `MULTISHOP_URL` (default `http://localhost:9103`) and a shared auth/multishop `LOGIN_SERVICE_TOKEN` of at least 32 characters. Full local login uses both the [registration](../../../deploy/compose.registration.yaml) and [multishop](../../../deploy/compose.multishop.yaml) overrides; see [deployment](../../../deploy/README.en.md#merchant-login-optional-override). No default merchant account or administrator is created. Complete RBAC, staff management and the shopping transaction lifecycle are not claimed by this increment.

### Platform password-then-slider login

Based on [design §3.5.1 (page 69)](../../../docs/网上商城系统--概要设计说明书.pdf#page=69), platform interface table §4.2.2, [requirements §3.5.8 (pages 94–95)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=94) and security design §7. Platform-service owns/verifies accounts; auth calls `/internal/platform-accounts/verify` and `/inspect` through Feign without reading platform tables.

`POST /mall4cloud_auth/ua/login` accepts `{"actorType":"PLATFORM","username":"platform_user","password":"123456"}`. Usernames require 4–16 letters/digits/underscores and cannot be numeric-only; passwords require only 6–16 Unicode code points without merchant character restrictions. A valid password returns only `actorType:"PLATFORM"`, `nextAction:"SLIDER"`, single-use `loginTicket` and `expiresIn:120`. Then `POST /mall4cloud_auth/ua/captcha/get` requires `{"actorType":"PLATFORM","loginTicket":"..."}`; `POST /mall4cloud_auth/ua/captcha/check` requires `{"actorType":"PLATFORM","verificationTicket":"...","track":{...}}`. Both stages share a 120-second deadline after password acceptance and are each single-use. Only a valid slider plus live credential-version check issues a token. Captcha defaults remain MERCHANT: platform selection cannot be omitted and merchant tickets cannot cross realms.

Platform sessions return `session:{actorType:"PLATFORM",staffId:"...",loginTime:...}` without shopId; internal identities also contain string `credentialVersion`. Session inspection at `/mall4cloud_auth/a/session`, refresh and logout reuse existing paths with isolated Redis `platform:*` namespaces, preserving member/merchant sessions. Tokens last 15 minutes and refresh up to 24 hours; every session check verifies live platform enabled state/version. Failure counters are independent: the fifth failure within ten minutes of the first freezes login for fifteen minutes; each account lease lasts fifteen seconds; outages do not count. Deadlines, DTOs, actor selection and freeze duration are supplemental implementation contracts rather than individually prescribed PDF values.

`POST /internal/platform-sessions/introspect` requires the login service secret and string `{token}`. Active returns `{"active":true,"identity":{"staffId":"...","credentialVersion":"..."}}`; invalid returns `{"active":false,"identity":null}`. Missing/wrong secrets return 403, non-string tokens 400, dependency outages 503. Member/merchant tokens cannot authenticate as platform staff. `ROLE_PLATFORM` identifies the actor only and grants no catalog/product write permission. Disabling/deleting an account or saving any account version invalidates previous tickets/sessions on their next live check.

Configure `PLATFORM_URL` (default `http://localhost:9112`) and `LOGIN_SERVICE_TOKEN` of at least 32 characters shared by auth/platform. The real Tianai slider/Redis cache are reused without a platform bypass. Auth Flyway V3 adds platform login audits. After slider success it transactionally records staff, version, connection IP, device/time and rechecks the deadline; Redis token issuance follows audit commit. Audit failure prevents issuance. Later Redis failure retains the committed audit; there is no cross-store transaction. See [platform](../platform/README.en.md#platform-staff-account-foundation-platform-db) for account persistence/trusted provisioning. Public platform staff CRUD, platform RBAC HTTP management and frontend completion are not claimed.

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
