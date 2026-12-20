# 身份认证（auth-service）

**简体中文** | [English](README.en.md)

职责：登录、退出、刷新令牌、验证码。不负责角色授权或消费者注册。

设计接口前缀：`/mall4cloud_auth`。接口表中的代表路径或路径族：ua/login、ua/login_out、ua/captcha。消费者密码登录及商家密码后滑块登录、退出和刷新令牌已实现，见下文；平台密码后滑块登录也已接入，见下文。

- IDEA 入口：`com.nwpu.taobay.auth.AuthApplication`。
- 默认端口：9101；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/auth -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。

## 补充

### 已实现的注册验证码

依据[需求 §3.3.15（第 40–41 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=40)、[设计 §3.3.15（第 53–54 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=53)和 §5.1/5.4.2：auth 使用 Redis 管理验证码，通过 Feign 调用 biz 发送短信。

`POST /mall4cloud_auth/ua/sms/send` 请求为 `{"phone":"13800000000","purpose":"REGISTER"}`，成功返回 **204 空正文**。验证码为 6 位数字，自生成起有效 600 秒，Redis 只保存绑定手机号和用途的 HMAC 摘要。只有 biz 确认发送成功后才可消费；发送失败返回 503 并废弃本次验证码。接口、日志和 DTO 的字符串表示均不输出验证码。

`POST /internal/registration-codes/consume` 接收 `phone`、`purpose`、`code`，必须携带 `X-Registration-Service-Token`。成功返回 204；错误、过期或已使用返回 400；认证失败返回 403。该路径位于网关公开前缀之外，服务自身也验证密钥。Redis Lua 保证原子限流与单次消费；不跨服务读取 user 数据库。

60 秒重发间隔、每手机号自首次发送起的 24 小时窗口内最多 10 次发送、连续 5 次验证码错误后废弃，是当前实现参数，**并非 PDF 指定数值**。发送失败仍占用限额。生产环境还需在入口配置全局流量控制，短信供应商也应设置配额。

启动需配置 Redis 的 `SPRING_DATA_REDIS_HOST`、`SPRING_DATA_REDIS_PORT`（以及部署所需密码/TLS）、`BIZ_URL`、`REGISTRATION_SERVICE_TOKEN` 和独立的 `REGISTRATION_CODE_SECRET`。两个密钥至少 32 字符，不提交到 Git。服务间使用私网/TLS，不应向客户端分发密钥。Feign 超时为连接 2 秒、读取 3 秒，关闭请求日志，不自动重试。未配置密钥时验证码业务返回 503；Redis 不可用时健康检查也会失败。

`RegistrationCodesTests` 使用真实 Redis，覆盖过期、用途/手机号绑定、限流、错误次数、并发单次消费和短信故障；仅测试替换短信发送器。默认通过 Testcontainers 启动 Redis；受限环境可提供 `TAOBAY_TEST_REDIS_HOST/PORT` 指向专用测试实例。密码登录的测试见下文。

### 已实现的消费者密码登录

依据[需求 §3.3.16（第 42 页起）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=42)、[设计 §3.3.15 的账号密码备选入口（第 53–54 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=53)、接口表 §4.1.1 和安全设计 §7。auth 通过 Feign 调用 user 的内部凭据校验，不读取会员库；user 使用 BCrypt 验证，返回有效会员的 ID、等级与积分快照。

| 方法与路径 | 请求/结果 |
|---|---|
| `POST /mall4cloud_auth/ua/login` | `{"phone":"13800000000","password":"Example123!"}`；成功 200，返回 `accessToken`、`tokenType: "Bearer"`、`expiresIn`（秒）及 `session` |
| `GET /mall4cloud_auth/a/session` | 携带 `Authorization: Bearer <token>`；返回当前会话快照 |
| `POST /mall4cloud_auth/ua/token/refresh` | 携带当前 Bearer；返回新令牌，旧令牌立即失效 |
| `POST /mall4cloud_auth/ua/login_out` | 携带当前 Bearer；撤销该会话，返回 204 |

`session` 包含 `member: {memberId, membershipLevel, points}`、`loginTime`（Unix 秒）和 `channel`（由 User-Agent 判断 `MOBILE`/`WEB`）。ID 和积分以字符串返回。输入错误 400、密码错误或未注册 401（未注册有明确提示）、第五次连续错误及锁定期间 423、同一手机号正在校验时 429、依赖故障 503。成功密码校验清除连续错误；服务故障不累计错误。第五次错误起锁定 900 秒，期间正确密码也拒绝。这里遵循需求书的“连续 5 次错误锁定 15 分钟”；设计 §7 的“10 分钟内 5 次”示例不额外引入统计窗口。

PDF 未限定令牌格式与有效期。当前补充契约采用 Redis 随机会话令牌，单次有效 15 分钟，刷新最多延续至首次登录后 24 小时。Redis 只存令牌 SHA-256 摘要与会话信息；Lua 原子刷新确保并发刷新只有一个成功。Spring Security 校验上述受保护接口，响应禁止缓存。user 已接入消费者本人资料的会话校验；其他业务服务尚未接入授权，也未实现权益状态模型、前端按来源跳转、短信登录及协议勾选页面；这不代表整个登录场景验收完成。

auth 数据库新增 Flyway `V1__create_member_login_audit.sql`。凭据通过后先写入时间、连接来源 IP、设备和渠道审计，再签发令牌；审计失败不签发。MySQL 与 Redis 无跨库事务，若后续令牌存储失败，审计仍保留为一次凭据验证记录。IP 取连接对端，不信任任意 `X-Forwarded-For`；经网关时记录网关地址，真实客户端 IP 的可信代理链配置仍待完成。

新增独立 `LOGIN_SERVICE_TOKEN`，auth/user 共享，至少 32 字符，不复用注册密钥。user 的 `POST /internal/member-credentials/verify` 必须携带 `X-Login-Service-Token`，位于网关公开前缀外。`USER_URL` 默认 `http://localhost:9105`；Compose 覆盖文件会配置容器地址。密钥缺失时登录返回 503。Redis 连接超时为 2 秒、命令超时为 3 秒，存储故障返回 503，不能继续认证。

`LoginFlowTests` 使用真实 MySQL/Redis 与凭据 HTTP 测试服务，覆盖锁定、成功重置、故障不计次、校验租约、审计失败、过期、并发刷新与退出；`CredentialEndpointTests` 验证真实 BCrypt 和禁用账号。项目级真实服务测试见 [tests](../../../tests/README.md)。

### 供 user 调用的内部会话校验

`POST /internal/member-sessions/introspect` 接收 `{"token":"<会员令牌>"}`，必须携带独立登录服务密钥对应的 `X-Login-Service-Token`。该路径不在网关公开前缀内，服务自身也检查密钥。有效会话返回 200 `{"active":true,"memberId":"..."}`；过期、撤销、已刷新或格式错误的令牌返回 200 `{"active":false,"memberId":null}`。密钥错误或未配置返回 403，Redis 故障返回 503。响应不缓存、不回显令牌，不输出令牌日志；DTO 字符串表示已脱敏。

此为已有 Redis 会话的补充内部契约，不是通用 OAuth 授权服务器或完整 RFC 7662 端点。user 通过 Feign 实时调用，再检查自身会员账号状态与数据归属。auth 不向 user 分发 Redis 凭据，user 不跨库读取会话。刷新、退出与过期使用同一 Redis 状态，无认证结果缓存延迟。接口验证覆盖真实 Redis 的过期、刷新、退出、服务鉴权和存储故障。

### 商家密码后滑块登录

依据[设计 §3.4.1（第 58 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=58)的“先校验用户名密码，再触发滑块验证码”、接口表 §4.2.1、§5.2/5.4.2 与 §7，以及[需求 §3.4.9（第 69–71 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=69)的商家账号规则。multishop 保存和校验商家凭据，auth 通过 Feign 调用，不读取店铺数据库。消费者原有请求无需增加字段；商家必须显式选择独立账号域。

| 方法与路径 | 请求/结果 |
|---|---|
| `POST /mall4cloud_auth/ua/login` | `{"actorType":"MERCHANT","username":"shop_user","password":"Example_123"}`；密码通过只返回 `actorType: "MERCHANT"`、`nextAction: "SLIDER"`、一次性 `loginTicket` 和 `expiresIn: 120`，不签发访问令牌 |
| `POST /mall4cloud_auth/ua/captcha/get` | `{"loginTicket":"..."}`；消费该 ticket，返回 `verificationTicket`、剩余 `expiresIn` 和 Tianai `captcha` 图形数据 |
| `POST /mall4cloud_auth/ua/captcha/check` | `{"verificationTicket":"...","track":{...}}`；`track` 使用 Tianai `ImageCaptchaTrack` 的图像尺寸、起止时间及拖动轨迹字段；验证通过才返回 Bearer 令牌 |
| `GET /mall4cloud_auth/a/session` | 商家 Bearer 返回 `{"actorType":"MERCHANT","staffId":"...","shopId":"...","loginTime":...}` |
| `POST /mall4cloud_auth/ua/token/refresh` / `POST /mall4cloud_auth/ua/login_out` | 商家 Bearer 分别旋转令牌/撤销本次会话；刷新后旧令牌立即失效，退出返回 204 |

两阶段 ticket 共用首次密码通过后的 **120 秒总期限**，取图不会重新延长期限；每阶段原子单次消费。已消费、错误或过期返回 401，ticket 消费后取图或验证失败，需重新进行密码认证。严格验证字符串 JSON 字段，商家请求混入 `phone`、消费者请求混入 `username`、不支持的账号域或非法轨迹返回 400。商家身份包含字符串 `staffId`、`shopId`、`credentialVersion`；取图前、滑块通过后及每次商家会话校验都会通过 Feign 向 multishop 重新确认账号存在、启用、店铺归属及版本。账号每次保存均推进版本，禁用、删除或版本变化使原 challenge 与 session 无效。店铺启用状态模型仍待实现，当前检查不代表已经验证店铺运营状态。

商家密码失败使用独立 Redis 命名空间：自首次失败起的 10 分钟窗口内第 5 次失败冻结 15 分钟，同一账号校验租约 15 秒；成功密码校验清除失败记录，依赖故障不计次。第 5 次失败和冻结期返回 423，并发校验返回 429。设计 §7 给出“10 分钟内连续失败 5 次临时冻结”的示例；冻结 15 分钟、租约 15 秒、ticket 时限及单次消费属于补充实现参数，不套用消费者的无窗口连续错误规则。

滑块使用 Tianai Captcha **1.5.6** 真实生成与匹配，Redis 缓存支持跨 auth 节点，不依赖本机内存缓存。没有生产绕过开关。可用 `merchant.captcha.background-resources`（环境变量 `MERCHANT_CAPTCHA_BACKGROUND_RESOURCES`）配置以逗号分隔的 `classpath:` / `file:` 背景资源，默认使用依赖内置素材；`file:` 路径须在容器内可读。前端滑块组件与登录跳转页面尚未实现。

会员与商家复用 `OpaqueSessions` 的原子令牌存储机制，但 Redis 命名空间隔离；保留既有会员令牌格式、键、刷新和退出契约。商家令牌同样单次有效 15 分钟、最长延续至首次登录后 24 小时。`ROLE_MERCHANT` 仅标识身份，**不授予商品、员工或按钮操作权限**；业务接口仍须通过 RBAC 和店铺数据权限校验。

auth 新增 Flyway `V2__create_merchant_login_audit.sql`，仅在滑块成功且账号有效后，先记录员工、店铺、凭据版本、时间、连接来源 IP 和设备，再签发令牌；审计失败不签发。原 V1 不修改。依赖故障返回 503，不能继续认证。跨 MySQL/Redis 无事务、来源 IP 的可信代理链限制与消费者登录相同。

`POST /internal/merchant-sessions/introspect` 接收 `{"token":"<商家令牌>"}`，要求 `X-Login-Service-Token`。有效时返回 `{"active":true,"identity":{"staffId":"...","shopId":"...","credentialVersion":"..."}}`，无效时返回 `{"active":false,"identity":null}`。不接受会员令牌；非字符串 token 返回 400，密钥缺失或错误 403，依赖故障 503。该路径位于网关公开前缀之外、禁止缓存，也不向业务服务分发 Redis 凭据。

配置 `MULTISHOP_URL`（默认 `http://localhost:9103`）与 auth/multishop 共享的 `LOGIN_SERVICE_TOKEN`（至少 32 字符）。本地完整登录部署须同时使用 [registration](../../../deploy/compose.registration.yaml) 与 [multishop](../../../deploy/compose.multishop.yaml) 覆盖文件，见[部署说明](../../../deploy/README.md#商家登录可选覆盖配置)。这不创建默认商家账号或管理员，也不代表完整 RBAC、员工管理或商城交易链路已经完成。

### 平台密码后滑块登录

依据[设计 §3.5.1（第 69 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=69)、平台接口表 §4.2.2、[需求 §3.5.8（第 94–95 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=94)及安全设计 §7。账号由 platform 服务保存并验证，auth 使用 Feign 调用 `/internal/platform-accounts/verify` 和 `/inspect`，不读取平台数据库。

`POST /mall4cloud_auth/ua/login` 使用 `{"actorType":"PLATFORM","username":"platform_user","password":"123456"}`，用户名遵循 4–16 位数字字母下划线且非纯数字，密码仅限 6–16 个 Unicode 码点，不套商家字符规则。成功密码认证仅返回 `actorType:"PLATFORM"`、`nextAction:"SLIDER"`、一次性 `loginTicket`、`expiresIn:120`。随后 `POST /mall4cloud_auth/ua/captcha/get` 必须带 `{"actorType":"PLATFORM","loginTicket":"..."}`；`POST /mall4cloud_auth/ua/captcha/check` 必须带 `{"actorType":"PLATFORM","verificationTicket":"...","track":{...}}`。两阶段共用密码通过后 120 秒期限且各单次消费，滑块成功并实时确认版本后才签发令牌。captcha 缺省账号域仍是 MERCHANT，不能省略平台选择，也不能交叉使用商家 ticket。

平台会话返回 `session:{actorType:"PLATFORM",staffId:"...",loginTime:...}`，没有 shopId；内部身份另带字符串 `credentialVersion`。访问 `/mall4cloud_auth/a/session`、刷新和退出复用原路径，平台使用独立 Redis `platform:*` 命名空间，不改变会员或商家会话。令牌有效 15 分钟、最长续期 24 小时；每次会话校验实时检查平台账号启用/版本。平台锁定计数亦独立，首次失败起 10 分钟内第五次失败冻结 15 分钟，同账号租约 15 秒，依赖错误不计次。期限、DTO、账号域字段及锁定时长是补充实现参数；PDF 要求密码后滑块但未逐项规定这些数值。

`POST /internal/platform-sessions/introspect` 要求登录服务密钥和字符串 `{token}`，有效返回 `{"active":true,"identity":{"staffId":"...","credentialVersion":"..."}}`，无效返回 `{"active":false,"identity":null}`；缺失/错误密钥 403、非字符串 token 400、依赖故障 503。会员/商家令牌不能被识别为平台身份。`ROLE_PLATFORM` 只标识身份，不自动授予目录或商品写权限。账号禁用、删除或任意账号保存导致版本变化后，旧 ticket/session 即无法通过当前校验。

配置 `PLATFORM_URL`（默认 `http://localhost:9112`），由 auth 与 platform 共享至少 32 字符 `LOGIN_SERVICE_TOKEN`。复用真实 Tianai 滑块与 Redis 缓存；没有平台滑块绕过开关。auth Flyway V3 新增平台登录审计，滑块成功后在事务内记录平台员工、版本、连接 IP、设备和时间并再次检查 deadline，提交审计后才签发 Redis 令牌；审计失败不签发。Redis 随后失败仍会保留已提交审计，跨库没有事务。平台账号持久化和可信初始配置见 [platform](../platform/README.md#平台员工账号基础platform-db)。本段不宣称公开平台员工 CRUD、平台 RBAC HTTP 管理或前端已完成。

## 接口原文对照

以下为两份文档的设计记录，不代表已经实现。按调用端和原表序号保留重复路径；地址仅合并排版空白，保留原文端口、拼写和重复斜杠。两表都未逐项声明 HTTP 方法。相关业务章节是场景对照，不替代接口契约。

### 用户端

#### 用户端 #1 · 用户登录

**设计原文**（§4.1.1，[PDF 第 85 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=85)）：`http://localhost:9101/mall4cloud_auth/ua/login` ｜ 用户登录

**需求原文**（接口表 #1，[PDF 第 111 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111)）：`http://localhost:9101/mall4cloud_auth/ua/login` ｜ 用户登录

相关场景原文：[需求 §3.3.16 会员体系-登录](#r-3-3-16)。

相关设计原文：[设计 §3.3.15 会员体系-登录界面定义](#d-3-3-15)。

#### 用户端 #2 · 退出登录

**设计原文**（§4.1.1，[PDF 第 85 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=85)）：`http://localhost:9101/mall4cloud_auth/ua/login_out` ｜ 退出登录

**需求原文**（接口表 #2，[PDF 第 111 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111)）：`http://localhost:9101/mall4cloud_auth/ua/login_out` ｜ 退出登录

相关场景原文：[需求 §3.3.16 会员体系-登录](#r-3-3-16)。

相关设计原文：[设计 §3.3.15 会员体系-登录界面定义](#d-3-3-15)。

#### 用户端 #3 · 刷新token

**设计原文**（§4.1.1，[PDF 第 85 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=85)）：`http://localhost:9101/mall4cloud_auth/ua/token/refresh` ｜ 刷新token

**需求原文**（接口表 #3，[PDF 第 111 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111)）：`http://localhost:9101/mall4cloud_auth/ua/token/refresh` ｜ 刷新token

相关场景原文：[需求 §3.3.16 会员体系-登录](#r-3-3-16)。

相关设计原文：[设计 §3.3.15 会员体系-登录界面定义](#d-3-3-15)。


### 商户端

#### 商户端 #1 · 用户登录

**设计原文**（§4.2.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9101/mall4cloud_auth/ua/login` ｜ 用户登录

**需求原文**（接口表 #1，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9101/mall4cloud_auth/ua/login` ｜ 用户登录

相关场景原文：[设计 §3.4.1 登录界面定义](#d-3-4-1)。

#### 商户端 #2 · 退出登录

**设计原文**（§4.2.1，[PDF 第 90–91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9101/mall4cloud_auth/ua/login_out` ｜ 退出登录

**需求原文**（接口表 #2，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9101/mall4cloud_auth/ua/login_out` ｜ 退出登录

相关场景原文：[设计 §3.4.1 登录界面定义](#d-3-4-1)。

#### 商户端 #3 · 获取验证码

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9101/mall4cloud_auth/ua/captcha/get` ｜ 获取验证码

**需求原文**（接口表 #3，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9101/mall4cloud_auth/ua/captcha/get` ｜ 获取验证码

相关场景原文：[设计 §3.4.1 登录界面定义](#d-3-4-1)。

#### 商户端 #4 · 验证码验证

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9101/mall4cloud_auth/ua/captcha/check` ｜ 验证码验证

**需求原文**（接口表 #4，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9101/mall4cloud_auth/ua/captcha/check` ｜ 验证码验证

相关场景原文：[设计 §3.4.1 登录界面定义](#d-3-4-1)。

### 平台端

#### 平台端 #1 · 用户登录

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9101/mall4cloud_auth/ua/login` ｜ 用户登录

**需求原文**（接口表 #1，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9101/mall4cloud_auth/ua/login` ｜ 用户登录

相关场景原文：[设计 §3.5.1 登录界面定义](#d-3-5-1)。

#### 平台端 #2 · 退出登录

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9101/mall4cloud_auth/ua/login_out` ｜ 退出登录

**需求原文**（接口表 #2，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9101/mall4cloud_auth/ua/login_out` ｜ 退出登录

相关场景原文：[设计 §3.5.1 登录界面定义](#d-3-5-1)。

#### 平台端 #3 · 获取验证码

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9101/mall4cloud_auth/ua/captcha/get` ｜ 获取验证码

**需求原文**（接口表 #3，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9101/mall4cloud_auth/ua/captcha/get` ｜ 获取验证码

相关场景原文：[设计 §3.5.1 登录界面定义](#d-3-5-1)。

#### 平台端 #4 · 验证码验证

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9101/mall4cloud_auth/ua/captcha/check` ｜ 验证码验证

**需求原文**（接口表 #4，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9101/mall4cloud_auth/ua/captcha/check` ｜ 验证码验证

相关场景原文：[设计 §3.5.1 登录界面定义](#d-3-5-1)。

### 需求正文原文（同一章节仅收录一次）

<a id="r-3-3-16"></a>

#### §3.3.16 会员体系-登录

[查看原 PDF（第 42 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=42)

> ##### 3.3.16.1 描述和优先级
>
> - 描述：会员登录功能是商城系统会员体系中用户进入系统的关键入口，支持已注册会员通过移动端 、PC 端网页等渠道，提交账号信息完成身份验证，获取系统访问权限。
> - 优先级：高
>
> ##### 3.3.16.2 输入
>
> - 登录渠道标识：系统自动识别用户登录渠道（移动端/PC 端）
> - 账户类型选择：手机号登录
> - 账号信息：手机号登录，输入 11 位中国大陆手机号（与注册时一致）
> - 登录密码或验证码：用户输入注册时设置的密码或短信验证码
>
> ##### 3.3.16.3 操作
>
> - 身份校验：系统查询数据库，若输入的账号（手机号 / 邮箱 / 账号名）未注册，提示 “该账号未注册，请先注册”；
> - 密码或验证码正确性校验：对于密码登录方式，系统将输入的密码加密后与数据库中存储的加密密码比对，不一致时提示 “密码错误，请重新输入”，连续 5 次错误则临时锁定账号 15 分钟，提示 “密码错误次数过多，账号已临时锁定，请 15 分钟后再试”； 对于手机验证码登录方式，校验输入的验证码与系统发送的是否一致、是否在有效期内，不一致或过期时提示对应错误（如 “验证码错误”“验证码已过期”）；
> - 登录授权：所有校验通过后，系统生成登录令牌（Token），包含会员 ID、登录时间、登录渠道等信息，有效期，用于后续系统内操作的身份验证；
> - 同步更新会员登录记录，包括本次登录时间、登录 IP、登录设备信息（如设备型号、浏览器版本）至登录日志数据库；
> - 信息同步与跳转：系统从会员数据库获取会员的基础信息（会员 ID、等级、积分等）和权益状态，同步至当前登录会话，确保会员在系统内可正常使用各项功能；根据登录前的操作场景自动跳转：若登录前在浏览商品页面，跳转至该商品页面；若直接进入登录页，跳转至商城首页；若从订单提交页跳转至登录页，登录后返回订单提交页。
>
> ##### 3.3.16.4 输出
>
> - 登录过程中，实时在输入框旁或页面顶部显示校验错误提示（如 “账号未注册”“密码错误”“验证码过期” 等）；
> - 登录成功后生成登录令牌（Token），存储于客户端（如浏览器 Cookie、APP本地存储），用于后续请求的身份验证；
> - 跳转至对应的目标页面（如首页、商品页、订单页），页面加载会员的个性化信息（如会员等级标识、可用积分、收藏的商品等）；
> - 开放会员专属功能权限，如查看个人订单历史、使用积分兑换商品、参与会员专享活动等；

### 设计正文原文（同一章节仅收录一次）

<a id="d-3-3-15"></a>

#### §3.3.15 会员体系-登录界面定义

[查看原 PDF（第 53 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=53)

> ##### 界面分析及操作
>
> - 界面内容包括：手机号输入框、验证码输入框、登录按钮、注册与协议说明
> - 界面功能：
>   - 身份验证：通过手机号 + 验证码的组合，验证用户身份真实性，确保登录用户为手机号持有者，保障账号安全；
>   - 协议告知与确认功能：明确展示服务条款与隐私策略链接，通过勾选框强制用户确认已阅读并同意，既保障用户对平台规则的知情权，也满足平台合规运营需求；
>   - 提供账号登录备选入口，满足不同用户登录习惯。
> - 界面操作：
>   - 手机号输入：点击手机号输入框，唤起键盘，输入 11 位手机号码，系统可实时校验格式；
>   - 验证码输入：点击验证码输入框，唤起键盘，输入获取到的 6 位短信验证码，等待登录操作；
>   - 验证码获取操作：填写正确格式手机号后，点击 “获取验证码” 按钮，系统执行：校验手机号格式与有效性；向该手机号发送包含验证码的短信，按钮状态变为 “重新获取（倒计时）” ，限制短时间内重复获取，避免短信轰炸；
>   - 协议勾选：点击协议说明前的单选框，勾选同意协议（必须勾选方可登录 ）；
>   - 触发登录：点击 “登录” 按钮，系统校验通过则完成登录，跳转至系统首页；校验不通过则弹出提示，引导用户修正；
>   - 点击 “账号登录” 入口，跳转至账号密码登录页面，用户可输入账号、密码完成登录。

<a id="d-3-4-1"></a>

#### §3.4.1 登录界面定义

[查看原 PDF（第 58 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=58)

> ##### 界面分析及操作
>
> - 界面内容包括：输入用户名、密码、登录按钮等
> - 界面功能：用于用户登录网站
> - 界面操作：用户输入账号、密码，点击登录按钮，校验用户名密码，触发滑块验证码，验证通过后跳转页面。

<a id="d-3-5-1"></a>

#### §3.5.1 登录界面定义

[查看原 PDF（第 69 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=69)

> ##### 界面分析及操作
>
> - 界面内容包括：输入用户名、密码、登录按钮等
> - 界面功能：用于用户登录网站
> - 界面操作：用户输入账号、密码，点击登录按钮，校验用户名密码，触发滑块验证码，验证通过后跳转页面。
