# 消费者（user-service）

**简体中文** | [English](README.en.md)

职责：注册、个人资料、地区和收货地址。登录由 auth 提供；积分接口待补充设计。

设计接口前缀为 `/mall4cloud_user`。已实现注册、本人会员基础详情、省市区查询、本人收货地址列表和新增地址。单条地址查询、修改和删除独立交付。

- IDEA 入口：`com.nwpu.taobay.user.UserApplication`。
- 默认端口：9105；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/user -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。

## 补充

### 关于**凭据由谁保存、谁校验**

`user` 保存会员账号和密码哈希；

`auth` 负责验证码、登录和发令牌。登录时由 `auth` 调用仅服务间可访问的凭据校验接口，拿到会员 ID 和校验结果，不直接读 `user` 的表。

注册时反向调用 `auth`，校验并消费绑定到该手机号、该注册用途的验证码。

### 已实现的账号持久化基础

设计依据为[需求 §3.3.15（PDF 第 40–41 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=40)的会员注册规则、[设计 §7（PDF 第 116 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=116)的 BCrypt 要求，以及[设计 §5.4.2（PDF 第 110 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=110)的 Leaf ID 服务。表名、字段类型和内部 Java 方法是实现细节，不是 PDF 已定义的接口契约。

Flyway 迁移创建会员账号表，保存会员 ID、唯一手机号、BCrypt 密码哈希、注册渠道、启用状态与创建时间，并将会员等级初始化为“普通会员”（`ORDINARY`）、积分初始化为 0。手机号唯一性由数据库约束保证，支持并发创建冲突检测。`V2` 在保留已推送 `V1` 的基础上补齐初始会员信息并移除自增 ID，兼容已应用 `V1` 的开发数据库。

内部组件 `MemberAccounts` 提供账号创建和密码校验；创建时由调用方传入唯一会员 ID，数据库不自行生成 ID，注册流程通过 Feign 接入设计指定的 Leaf。密码校验只返回会员 ID，不对外返回密码哈希。密码限制为 6–20 位，并包含字母（大小写合为一类）、数字、特殊符号中的至少两类；禁用账号不能通过密码校验。调用方必须先完成短信验证码、确认密码及协议校验，再调用创建方法。

注册 HTTP 接口、Leaf 调用和验证码消费见下文；凭据校验 HTTP 接口见下文，登录失败锁定与令牌由 auth 实现。需求与设计的注册页面描述不一致时，当前数据校验依据需求 §3.3.15。

`MemberAccountsTests` 使用真实 MySQL 验证迁移、密码哈希、独立盐值、账号状态和并发手机号唯一性，沿用现有 Testcontainers 配置。

### 注册接口与外部依赖

`POST /mall4cloud_user/ua/user/register` 接收 `phone`、`password`、`confirmPassword`、`code`、`agreementsAccepted`。最后一个字段表示同时同意《用户注册协议》《隐私政策》《会员服务条款》。所有格式、确认密码、协议及手机号重复检查通过后，才通过 Feign 调用 auth 消费 `REGISTER` 验证码；随后调用 Leaf 号段接口并保存账号。密码还须与账号不同。注册渠道由服务根据 User-Agent 推断为 `MOBILE` 或 `WEB`，不是客户端指定的业务字段，也不用于授权。

成功返回 **201**，例如 `{"memberId":"9007199254740993","nextAction":"LOGIN"}`。ID 使用字符串以避免前端数值精度丢失；不返回密码、验证码或登录令牌。客户端应按需求跳转登录页。校验失败为 400，已注册手机号为 409，数据库或依赖故障为 503；错误响应为 Problem Detail。数据库唯一约束继续处理并发注册冲突。

配置 `AUTH_URL`、`LEAF_URL`、`LEAF_MEMBER_KEY` 和至少 32 字符的 `REGISTRATION_SERVICE_TOKEN`（与 auth、biz 一致）。Leaf 客户端采用[美团 Leaf 原生接口](https://github.com/Meituan-Dianping/Leaf/blob/master/leaf-server/src/main/java/com/sankuai/inf/leaf/server/controller/LeafController.java) `GET /api/segment/get/{key}`，仅接受正整数 ID。需部署真实 Leaf、配置对应号段；没有本地随机 ID 或自增回退。Feign 连接/读取超时为 2/3 秒，不自动重试或记录请求。

验证码消费与 MySQL 写入不构成分布式事务。消费成功后若 Leaf 或数据库失败，验证码保持已消费，用户须重新获取；不能为了重试恢复已用验证码。重复手机号在调用 auth 前检查，并在写入时再次由唯一约束保证。HTTP 方法、DTO、错误码、渠道推断、失败重试策略属于补充实现契约，并非原文已定义；完整流程按需求 §3.3.15，保留概要设计中简化注册界面的原文对照。

`RegistrationTests` 使用真实 MySQL 和 HTTP 测试替身验证 Feign 契约、Leaf 大整数、初始化会员资料、输入校验顺序、手机号冲突及依赖失败。真实短信供应商与前端登录跳转仍待接入；密码登录已由 auth 实现。[可选注册部署配置](../../../deploy/README.md)补齐 Redis/Leaf 和服务环境变量；短信供应商及前端未接入，完整注册仍不可用。基础容器数据库配置修复单独由 PR #8 跟踪。

### 登录凭据内部接口

`POST /internal/member-credentials/verify` 仅供 auth 调用，要求独立的 `LOGIN_SERVICE_TOKEN`（至少 32 字符）对应的 `X-Login-Service-Token` 请求头。校验 BCrypt 与账号启用状态，返回 `VALID`/`INVALID`/`UNREGISTERED` 及有效会员的 ID、等级、积分快照，不返回密码散列。网关不转发此内部路径；锁定、会话和审计属于 auth。详见 [auth 接口](../auth/README.md)。

### 消费者会员接口的身份校验与本人资料

依据[概要设计 §4.1.1 的会员详情接口（第 90 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)、§5.2 的服务间调用和[§7 的令牌验证及数据访问边界（第 116 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=116)，user 使用 Spring Security，通过 Feign 调用 auth 的内部会话校验。每次请求重新校验令牌与本地账号启用状态，不缓存验证结果，不读取 auth 数据库或直接访问其 Redis。

`GET /mall4cloud_user/a/user/ma/user_detail_info` 必须携带 `Authorization: Bearer <token>`，只返回当前会员的 `memberId`、`phone`、`membershipLevel`、`points`、`createdAt`（ISO 8601 UTC）。ID 与积分为字符串。身份来自验证后的会话，忽略 `X-Member-Id`/`X-User-Id` 等外部身份头；接口不接受查询参数，传入 `memberId`、`userId` 等选择器返回 400。查询按会话会员 ID 和 `ACTIVE` 状态限定，返回数据库当前值，不返回密码散列。响应禁止缓存。

原接口表写作 `/mall4cloud_user/a/user//ma/user_detail_info`，重复斜杠保留在下方原文对照；本实现采用上面的规范化单斜杠路径，不放宽 Spring Security 的路径防火墙。HTTP 方法与返回字段属于补充实现契约。当前表尚无头像、昵称或权益模型，因此此接口只提供已有会员基础资料，未实现资料编辑或完整个人中心。

| 路径 | 当前访问规则 |
|---|---|
| `GET /actuator/health`，`POST /mall4cloud_user/ua/user/register` | 无需登录；注册仍执行原有格式、协议和验证码校验 |
| `GET /mall4cloud_user/area/list`、`GET /mall4cloud_user/area/list_by_pid` | 公开只读，支持全量及按父级查询 |
| `POST /internal/member-credentials/verify` | 服务密钥验证，保持原有规则，网关不转发 |
| `/mall4cloud_user/a/**`、`/mall4cloud_user/user_addr` 及其子路径 | 本人详情和收货地址接口必须验证消费者会话 |
| 其他路径（包含商户 `/m/**`、平台 `/p/**`） | 默认拒绝；消费者令牌不授予商户或平台权限 |

缺少、伪造、过期、已刷新或已退出的令牌返回 401；当前账号已禁用或删除也返回 401。有效消费者访问未授权路径返回 403。auth、Redis、服务认证配置或会员数据库故障返回 503，不能跳过校验。`AUTH_URL` 默认为 `http://localhost:9101`，`LOGIN_SERVICE_TOKEN` 复用 auth/user 已有的独立登录服务密钥（至少 32 字符），Feign 连接/读取超时为 2/3 秒，不自动重试或记录请求正文。直连 user 也执行相同规则；网关继续负责路由。

这是消费者本人数据边界的增量，不替代设计中的完整 RBAC、按钮权限或其他业务服务授权。`MemberAuthorizationTests` 使用真实 MySQL 与 auth HTTP 测试服务验证两名会员隔离、伪造身份头、禁用/删除账号、默认拒绝和依赖故障。真实 auth/user/网关联调见 [tests](../../../tests/README.md)。

### 新增本人收货地址（#50）

`POST /mall4cloud_user/user_addr` 使用上述会员会话，不接受查询参数。仅允许以下四个字符串字段，使用 `application/json`：

```json
{"recipient":"王小明","phone":"13800000001","districtId":"610116","detail":"测试路一号"}
```

- 收件人和详细地址去除首尾空白后分别最多 64 和 255 个 Unicode 码点，禁止空白内容、控制符和换行。电话为 7–15 位数字，可带前缀 `+`。区县使用 #47 返回的六位编码，省市和会员身份不从请求体读取。
- 成功返回 201 和 `{"addressId":"1000001"}`，禁止缓存。参数错误或重复字段返回 400，请求体超过 8 KiB 返回 413。非三级地区、未知地区或任一级不可用返回 422。取号和写入故障返回 503。请求不自动去重，响应丢失时先查询 #48 再决定是否重试。
- 复用 V11 和 `LEAF_URL`，独立使用 `member_address` 号段。旧库先按[部署说明](../../../deploy/README.md)初始化号段。取号前和保存时均以数据库当前地区状态为准。方法、字段和返回码是对接口表的补充约定。

### 本人收货地址列表（#48）

`GET /mall4cloud_user/user_addr/list` 使用上述会员会话。只按已验证的会员 ID 查询，忽略外部身份头。任何查询参数返回 400。成功时返回按地址 ID 数值降序排列的数组，无地址返回 `[]`。响应禁止缓存，数据库读取失败返回 503。

- 每条地址返回字符串 `addressId`、`recipient`、`phone`、`detail`，省市区编码和名称 `provinceId`、`provinceName`、`cityId`、`cityName`、`districtId`、`districtName`，以及布尔值 `supported`。
- [V11](src/main/resources/db/migration/V11__create_member_address.sql) 新建空表 `member_address`，关联会员和三级地区的内部主键。查询沿父级关联返回当前地区名称和六位编码。任一级停用或暂不支持时保留已存地址，返回 `supported=false`，供用户重新选择地区。
- [设计第 46 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=46)要求展示联系人、电话与收货地址，[需求 §3.3.9](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=28)使用收货地址 ID。HTTP 方法、字段和排序为补充实现约定。

### 省市区查询

用户端接口 #46、#47 支持匿名 GET。成功响应为按地区编码升序排列的数组，`id` 和 `pid` 均为字符串。

- `GET /mall4cloud_user/area/list` 返回所有可见地区，不接受参数。
- `GET /mall4cloud_user/area/list_by_pid?pid=0` 返回省级列表。传入首位非零的六位地区编码可查直属下级，例如 `pid=610000` 返回的西安市条目为 `{"id":"610100","pid":"610000","name":"西安市","supported":true}`。
- 台湾省保留为 `{"id":"710000","pid":"0","name":"台湾省","supported":false,"message":"暂不支持"}`。选择器遇到 `supported=false` 应显示 `message` 并停止选择，不能将该项当作可用的收货地址。直接查 `pid=710000` 返回 HTTP 422，响应包含 `code=AREA_UNSUPPORTED` 和 `detail=暂不支持`。
- 正常叶节点、已隐藏和未知编码返回 `[]`。缺失、重复、非法的 `pid` 或任一接口收到额外参数均返回 400。缓存需要加载但数据库不可用时返回 503。

#### 地区数据维护

Flyway [V3](src/main/resources/db/migration/V3__create_area.sql) 创建 MySQL 表 `area`，[V4](src/main/resources/db/migration/V4__seed_area.sql) 导入 3,468 条初始数据，来自 [@vant/area-data 2.2.0](src/main/resources/areas/LICENSE.txt)，已排除台湾省下级记录。这是收货地址选择数据，未与官方区划实时同步。

[V5](src/main/resources/db/migration/V5__enforce_exact_area_status.sql) 清理并禁止状态值末尾的空格。[V6](src/main/resources/db/migration/V6__update_shipping_areas.sql) 对照[民政部 2023 年区划代码](https://www.mca.gov.cn/mzsj/xzqh/2023/202301xzqh.html)和[中山市镇街名录](https://www.zs.gov.cn/links/zjjg.html)，停用港闸区、梅列区、长岛县、东升镇，更新民众街道、南朗街道的名称。中山镇街沿用商城六位编码。

[V7](src/main/resources/db/migration/V7__deduplicate_zones_and_update_jiayuguan.sql) 停用秦皇岛、长春、苏州、合肥、威海、郑州的 9 个重复园区别名，保留对应的完整名称或行政区。按[嘉峪关市镇街名录](https://www.jyg.gov.cn/zfxxgk/bmjdxzptlj/index.html)保留三镇，停用三个旧区和“市辖区”占位项，为雄关街道、钢城街道分配商城编码 `620296`、`620297`。

[V8](src/main/resources/db/migration/V8__retire_duplicate_zone_aliases.sql) 停用廊坊、淮安、扬州、宿州、济南、烟台、济宁、周口的 8 个重复简称，沿用 `411671` 显示[周口临港开发区](https://zklgkfq.zhoukou.gov.cn/)。

[V9](src/main/resources/db/migration/V9__require_visible_area_names.sql) 名称至少要包含一个不属于空白、控制符或格式符的字符。升级时，纯空白或仅含上述字符的记录保留原主键和编码，名称改为 `待核实-地区编码`。所有以 `待核实-` 开头的记录都会停用，连同下级一起隐藏。核实并改正名称后才能恢复可见。

[V10](src/main/resources/db/migration/V10__add_cenling_and_caohu.sql) 根据新疆维吾尔自治区政府 2026 年公告，在喀什地区下新增[岑岭县](https://www.xinjiang.gov.cn/xinjiang/tzgg/202603/285e5d25b8ad4eae8df6b0f0efe847f6.shtml)（653132），在自治区直辖县级行政区划下新增[草湖市](https://www.xinjiang.gov.cn/xinjiang/tzgg/202604/3691350b13064945947d8f78933ccb3e.shtml)（659013）。默认可见 3,447 条，含暂不支持的台湾省。

- 内部主键 `id` 和父键 `parent_id` 负责关联。对外的 `id` 使用 `area_code`，`pid` 使用父级的 `area_code`，省级父键在库中为 NULL。父级必须比子级高一级。
- 通过新版本迁移或受控数据库事务维护数据。先写父级再写子级，核对编码和同级名称后提交。保留旧主键与编码，停用时设 `status='DISABLED'`。暂不支持时设 `UNSUPPORTED`，该项可见且带提示。两种状态都隐藏整棵下级目录。恢复 `ACTIVE` 前应先核实并补齐下级数据。
- 各实例的两个接口共享本地缓存。首次查询及默认 5 分钟过期后的下一次查询读取 MySQL。环境变量 `AREA_CACHE_TTL` 支持 ISO 8601 时长，如 `PT1M`，`PT0S` 表示不缓存成功结果。
- 同一实例只执行一次并发刷新，其他请求最多等待 1 秒。刷新请求的 SQL 超时为 2 秒，单次网络读取超时最多 4 秒，使用后恢复连接原设置。这两个限制分别生效，整个请求可能耗时更长。等待超时或数据库访问失败时返回 503，不提供过期数据。数据库访问失败后 5 秒内直接返回 503，之后由下一次请求重试。

启动 Docker 后，从仓库根目录运行 `.\backend\mvnw.cmd -f backend/pom.xml -pl services/user -am verify`，使用隔离的 MySQL 8.4 验证迁移、查询、状态和缓存。

## 接口原文对照

以下为两份文档的设计记录，不代表已经实现。按调用端和原表序号保留重复路径；地址仅合并排版空白，保留原文端口、拼写和重复斜杠。两表都未逐项声明 HTTP 方法。相关业务章节是场景对照，不替代接口契约。

### 用户端

#### 用户端 #46 · 获取省市区地区信息列表

**设计原文**（§4.1.1，[PDF 第 89 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=89)）：`http://localhost:9105/mall4cloud_user/area/list` ｜ 获取省市区地区信息列表

**需求原文**（接口表 #46，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/area/list` ｜ 获取省市区地区信息列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #47 · 通过父级id获取区域列表

**设计原文**（§4.1.1，[PDF 第 89 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=89)）：`http://localhost:9105/mall4cloud_user/area/list_by_pid` ｜ 通过父级id获取区域列表

**需求原文**（接口表 #47，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/area/list_by_pid` ｜ 通过父级id获取区域列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #48 · 获取用户地址列表

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/user_addr/list` ｜ 获取用户地址列表

**需求原文**（接口表 #48，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/user_addr/list` ｜ 获取用户地址列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #49 · 获取用户地址

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/user_addr` ｜ 获取用户地址

**需求原文**（接口表 #49，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/user_addr` ｜ 获取用户地址

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #50 · 保存用户地址

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/user_addr` ｜ 保存用户地址

**需求原文**（接口表 #50，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/user_addr` ｜ 保存用户地址

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #51 · 更新用户地址

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/user_addr` ｜ 更新用户地址

**需求原文**（接口表 #51，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/user_addr` ｜ 更新用户地址

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #52 · 删除用户地址

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/user_addr` ｜ 删除用户地址

**需求原文**（接口表 #52，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/user_addr` ｜ 删除用户地址

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #53 · 用户头像昵称

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/a/user/simple_info` ｜ 用户头像昵称

**需求原文**（接口表 #53，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/a/user/simple_info` ｜ 用户头像昵称

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #54 · 获取用户详细信息

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/a/user//ma/user_detail_info` ｜ 获取用户详细信息

**需求原文**（接口表 #54，[PDF 第 115–116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9105/mall4cloud_user/a/user//ma/user_detail_info` ｜ 获取用户详细信息

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #55 · 更新用户信息

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/a/user//ma/update_user` ｜ 更新用户信息

**需求原文**（接口表 #55，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9105/mall4cloud_user/a/user//ma/update_user` ｜ 更新用户信息

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #56 · 用户注册接口

**设计原文**（§4.1.1，[PDF 第 90 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=90)）：`http://localhost:9105/mall4cloud_user/ua/user/register` ｜ 用户注册接口

**需求原文**（接口表 #56，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9105/mall4cloud_user/ua/user/register` ｜ 用户注册接口

相关场景原文：[需求 §3.3.15 会员体系-会员注册](#r-3-3-15)。

相关设计原文：[设计 §3.3.16 会员体系-会员注册界面定义](#d-3-3-16)。


### 商户端

#### 商户端 #70 · 获取用户列表

**设计原文**（§4.2.1，[PDF 第 97 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=97)）：`http://localhost:9105/mall4cloud_user/m/user/page` ｜ 获取用户列表

**需求原文**（接口表 #70，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9105/mall4cloud_user/m/user/page` ｜ 获取用户列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #71 · 获取用户表

**设计原文**（§4.2.1，[PDF 第 97 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=97)）：`http://localhost:9105/mall4cloud_user/m/user` ｜ 获取用户表

**需求原文**（接口表 #71，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9105/mall4cloud_user/m/user` ｜ 获取用户表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #72 · 更新用户表

**设计原文**（§4.2.1，[PDF 第 97 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=97)）：`http://localhost:9105/mall4cloud_user/m/user` ｜ 更新用户表

**需求原文**（接口表 #72，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9105/mall4cloud_user/m/user` ｜ 更新用户表

本条以两份接口表的原文为准，未关联独立的功能章节。

### 需求正文原文（同一章节仅收录一次）

<a id="r-3-3-15"></a>

#### §3.3.15 会员体系-会员注册

[查看原 PDF（第 40 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=40)

> ##### 3.3.15.1 描述和优先级
>
> - 描述：会员注册功能商城系统会员体系的基础入口，用于为新用户提供账号创建通道。该功能需支持用户通过移动端 、PC 端网页等渠道，填写必要信息完成注册，系统通过信息校验、账号激活等流程，生成会员账号并同步至会员体系，赋予用户商城会员身份，使其可享受会员专属权益（如积分累计、折扣优惠等），同时保障账号的安全性和唯一性
> - 优先级：高
>
> ##### 3.3.15.2 输入
>
> - 注册渠道标识：系统自动识别用户注册渠道；
> - 账号类型：支持使用手机号注册；
> - 账号信息；手机号注册，需输入 11 位中国大陆手机号（格式需符合手机号规范，首位为 1，第 2-3 位为运营商号段）；
> - 密码设置：用户需输入 6-20 位密码，密码需包含大小写字母、数字、特殊符号（如！@#$ 等）中的至少两种，且不能与账号信息相同；
> - 确认密码：用户再次输入与设置密码一致的内容，用于校验密码输入准确性。
> - 验证码：用户点击 “获取短信验证码” 后，系统向输入的手机号发送 6 位数字验证码，用户需在 10 分钟内输入收到的验证码。
> - 协议同意：用户需勾选 “我已阅读并同意《用户注册协议》《隐私政策》《会员服务条款》” 复选框，未勾选时无法提交注册。
>
> ##### 3.3.15.3 操作
>
> - 账号唯一性校验：系统查询数据库，若输入的手机号已存在注册账号，提示“该手机号已注册，请直接登录或找回密码”；
> - 对手机号、邮箱地址、密码、验证码的格式进行校验，不符合格式时实时提示错误原因（如 “请输入有效的手机号”“密码格式不符合要求” 等）；
> - 校验确认密码与设置密码是否一致，不一致时提示 “两次输入的密码不一致，请重新输入”；
> - 校验验证码是否与系统发送的一致，不一致时提示 “验证码错误，请重新输入”；
> - 校验验证码是否在有效期内，过期时提示 “验证码已过期，请重新获取”；
> - 若未勾选协议复选框，点击注册按钮时提示 “请阅读并同意相关协议”；
> - 所有信息校验通过后，系统生成唯一的会员 ID，并将账号信息（手机号 、加密后的密码、注册时间、注册渠道）存入会员数据库。
> - 自动为新会员初始化会员等级为 “普通会员”，积分账户初始化为 0，同步生成会员档案（包含注册时间、等级、积分等基础信息）。
> - 注册成功后，系统自动跳转至登录页面，并提示 “注册成功，请使用账号登录”。
>
> ##### 3.3.15.4 输出
>
> - 注册过程中，实时在输入框旁或页面顶部显示校验错误提示（如格式错误、验证码过期等）；
> - 注册成功后，页面显示 “注册成功！自动跳转至登录页”。
> - 会员数据库新增一条会员记录，包含会员 ID、账号（手机号）、加密密码、注册时间、注册渠道、会员等级、积分等信息。

### 设计正文原文（同一章节仅收录一次）

<a id="d-3-3-16"></a>

#### §3.3.16 会员体系-会员注册界面定义

[查看原 PDF（第 55 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=55)

> ##### 界面分析及操作
>
> - 界面内容包括：设置账户名称、设置登录密码、再次输入密码等
> - 界面功能：用于用户注册
> - 界面操作：用户输入账户名称、设置登录密码、再次输入密码用户注册账号
