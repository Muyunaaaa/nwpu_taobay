# 当前docker部署什么？

**简体中文** | [English](README.en.md)
1. 所有的jar服务
2. mysql
# 本地部署
## 对于Windows
### 安装docker desktop
如果使用windows系统，需要下载docker desktop
启动后，需要安装WSL子系统
输入`docker --version`查看是否同时出现client和server的信息，如果没有出现，请安装对应的wsl
> https://github.com/microsoft/WSL/releases
### 启动compose
注意，要启动docker compose之前，必须在目录下有.env配置文件，为了保证安全性，需要自行创建并配置。
> 可以使用https://www.lddgo.net/string/randompassword 生成随机密码，密码要求设为不同的、至少 24 位、仅含英文字母和数字的随机密码。
示例.env:
```txt
MYSQL_ROOT_PASSWORD = 你设置的密码
USER_DB_PASSWORD = 你设置的密码
AUTH_DB_PASSWORD = 你设置的密码
```
```bash
docker compose --env-file deploy/.env -f deploy/compose.yaml config --quiet # 配置检查
docker compose --env-file deploy/.env -f deploy/compose.yaml up -d # 启动全部镜像
docker compose --env-file deploy/.env -f deploy/compose.yaml ps # 检查运行状态
docker compose --env-file deploy/.env -f deploy/compose.yaml down # 停止
```
## 对于linux
待补充

# 部署至真实环境
待补充

## 注册依赖（可选覆盖配置）

依据[概要设计 §5.1/5.4.2（第 106–110 页）](../docs/网上商城系统--概要设计说明书.pdf#page=106)，注册链路使用 Redis、Feign、biz 短信服务及基于美团 Leaf 的 ID 服务。`compose.registration.yaml` 在现有部署之上增加 Redis、Leaf，配置 user/auth/biz 的服务地址、数据库与密钥，并等待依赖健康后启动 user。只运行商品/网关时无需使用此覆盖文件。数据库连接修复 PR #8 仍独立保留；覆盖文件也显式配置注册所需的 user 数据库。

在 `deploy/.env` 原有三项之外增加以下四项，各自使用不同的、至少 32 位字母和数字组成的随机值；不要提交真实值：

```dotenv
LEAF_DB_PASSWORD=<leaf-database-password>
REGISTRATION_SERVICE_TOKEN=<shared-registration-service-token>
REGISTRATION_CODE_SECRET=<independent-code-hmac-secret>
LOGIN_SERVICE_TOKEN=<independent-login-service-token>
```

`LEAF_MEMBER_KEY` 在本地覆盖文件中固定为 `member`，无需再生成配置。先按前文打包后端 JAR，再从仓库根目录执行：

```powershell
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml config --quiet
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml up --build -d mysql redis leaf auth user biz gateway
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml ps
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml down
```

已有 MySQL 数据卷不会重新运行初始化脚本。首次启用 Leaf 时，应先停止 user 及任何写入会员表的进程，再启用包含 `LEAF_DB_PASSWORD` 的 MySQL 配置并显式初始化：

```powershell
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml stop user leaf
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml up -d --wait mysql
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml exec -T mysql bash /docker-entrypoint-initdb.d/02-create-leaf.sh
```

然后执行上面的完整启动命令。脚本创建 `taobay_leaf`、仅有号段表 SELECT/UPDATE 权限的 `leaf_app`，并首次建立 `member` 号段。初始 ID 至少为 1000000，且高于当时已有的最大会员 ID；已有号段不会重置。起点和初始步长 1000 是本地实现参数，并非 PDF 指定数值。已有数据库账号的密码不会因重复执行脚本而改变，沿用其原密码。恢复备份时必须一起恢复会员数据与 Leaf 号段水位，并确保水位高于已发放 ID；不要删除号段表或重置其 `max_id`。

Leaf 镜像在构建阶段下载上游提交 `86a6441d263497b9f9ee321de13422b9c63f0c06`，验证归档 SHA-256，编译未经修改的 `leaf-core` 号段实现及必要类型；附带上游许可证与来源记录。项目只补充 Java 17/Spring Boot 3.5 的 HTTP、连接池适配，保留 `GET /api/segment/get/{key}` 契约，不自行实现取号算法，也不启用 Snowflake/ZooKeeper。它是独立的部署构建，不属于 backend Maven reactor；用 `docker compose ... build leaf` 构建。首次构建需访问 GitHub 与 Maven Central。

本地映射：Redis `127.0.0.1:6379`、Leaf `127.0.0.1:9115`。Redis 使用 AOF 且每次写入同步落盘，数据保存在独立卷中，普通 `down` 不删除该卷。不要用 `down -v` 清理正在使用的验证码数据。此配置面向本地开发，Redis 没有对外认证；线上应另行配置私网、认证/TLS及备份策略。

普通部署未启用短信发送器时，发送返回 503。用本人手机号验证完整注册请见[真实短信联调](live-sms.md)。服务健康不等于手机收信成功。

## 商家登录（可选覆盖配置）

`compose.multishop.yaml` 启用 multishop 的 `shop-db` 配置及独立数据库。配置独立的至少 24 位字母数字 `MULTISHOP_DB_PASSWORD`，以及与 auth 共享、至少 32 字符的 `LOGIN_SERVICE_TOKEN` 后，按[商家服务说明](../backend/services/multishop/README.md#商家员工账号基础shop-db)初始化已有 MySQL 数据卷并启动服务。Flyway V2 为既有账号增加凭据版本，不修改 V1；每次保存账号均推进版本，使旧登录 challenge/session 失效。不会创建默认管理员或员工。

auth 代码已接入[商家密码后滑块登录](../backend/services/auth/README.md#商家密码后滑块登录)，密码通过后只给一次性 ticket，滑块验证通过才签发独立商家会话。完整本地链路按 `compose.yaml`、`compose.registration.yaml`、`compose.multishop.yaml` 的顺序覆盖；后者设置 `MULTISHOP_URL=http://multishop:9103`，auth 等待 multishop 健康，并复用 registration 的 Redis 地址与 auth 健康检查。auth/multishop 使用相同登录服务密钥。先准备前文注册依赖的配置及 Leaf 初始化，再从仓库根目录执行：

```powershell
.\backend\mvnw.cmd -f backend/pom.xml package
$composeArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.registration.yaml', '-f', 'deploy/compose.multishop.yaml')
docker compose @composeArgs config --quiet
docker compose @composeArgs up -d --wait mysql
docker compose @composeArgs exec -T mysql bash /docker-entrypoint-initdb.d/03-create-multishop.sh
docker compose @composeArgs up --build -d mysql redis leaf biz multishop auth user gateway
docker compose @composeArgs ps
```

已有 MySQL 数据卷须显式执行上述 multishop 初始化；已有数据库密码不会被脚本改写。直启 auth 时配置 `MULTISHOP_URL`（默认 `http://localhost:9103`）、Redis、auth 数据库及共享 `LOGIN_SERVICE_TOKEN`，其余注册配置沿用前文。服务健康只证明依赖启动，不证明登录流程验收完成。

滑块由 Tianai Captcha 1.5.6 生成与验证，缓存放在 Redis，支持跨 auth 节点。可用 `MERCHANT_CAPTCHA_BACKGROUND_RESOURCES`（`merchant.captcha.background-resources`）指定逗号分隔的 `classpath:` / `file:` 背景资源，默认使用依赖内置素材；自定义文件须挂载到 auth 容器可读路径。两阶段 ticket 共用密码通过后 120 秒总期限，失败需重新密码认证，无生产跳过滑块开关。商家身份不自动授予按钮权限，已实现的商家权限与部署见 [RBAC 服务说明](../backend/services/rbac/README.md#商家权限基础已实现)；外部员工管理及店铺启用状态模型仍待接入；商家商品录入/回读/编辑见下文，完整发布场景尚未完成；已实现的商品目录写入见下方平台商品目录说明。

## 平台身份基础（可选覆盖配置）

[compose.platform.yaml](compose.platform.yaml) 放在 `compose.yaml` → `compose.registration.yaml` → `compose.multishop.yaml` → `compose.rbac.yaml` 之后。先完成这些依赖的数据库和 Leaf 初始化；尚未启用 RBAC 时，须先按 [RBAC 服务说明](../backend/services/rbac/README.md#商家权限基础已实现)配置独立的 `RBAC_DB_PASSWORD` 并初始化已有卷。然后在本地 `deploy/.env` 增加独立的 `PLATFORM_DB_PASSWORD`，至少 24 位字母和数字，不复用其他数据库密码。平台使用 `platform-db` 配置、独立 `taobay_platform` 数据库及 `platform_app` 账号，与 auth/RBAC 共用至少 32 字符的 `LOGIN_SERVICE_TOKEN`。覆盖文件给 auth 配置 `PLATFORM_URL=http://platform:9112`，并等待 platform 健康后启动 auth。

```powershell
.\backend\mvnw.cmd -f backend/pom.xml package
$platformArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.registration.yaml', '-f', 'deploy/compose.multishop.yaml', '-f', 'deploy/compose.rbac.yaml', '-f', 'deploy/compose.platform.yaml')
docker compose @platformArgs config --quiet
docker compose @platformArgs up -d --wait mysql
docker compose @platformArgs exec -T mysql bash /docker-entrypoint-initdb.d/07-create-platform.sh
docker compose @platformArgs up -d --build platform auth rbac
docker compose @platformArgs ps
```

已有 MySQL 数据卷必须显式运行初始化脚本；新卷会按文件顺序执行。脚本保留既有数据库账号密码，不删除或重建共享数据卷。Flyway 创建平台员工、账号及审计表；不会生成默认平台员工、账号、密码、角色或授权。初始配置须由受信流程完成操作员认证、精确授权、Leaf 业务 ID 分配及员工存在性校验，不能仅传入 operatorId 视为授权。详见 [platform](../backend/services/platform/README.md#平台员工账号基础platform-db)、[auth](../backend/services/auth/README.md#平台密码后滑块登录) 与 [RBAC](../backend/services/rbac/README.md#平台权限基础内部校验与可信-java-配置)。平台公开员工 CRUD、角色及菜单等管理 HTTP 接口仍待接入。健康检查不证明登录和授权业务验收完成。

平台覆盖文件配置 platform 的 `RBAC_URL=http://rbac:9102`，以及 rbac/auth 的 `PLATFORM_URL=http://platform:9112`；platform、auth、rbac 共用登录服务密钥。platform Flyway V2 增加删除 outbox，RBAC Flyway V3 增加员工墓碑。清理 worker 默认启用，首次及每轮间隔 10000 ms、每批最多 50 条（`platform.staff-cleanup-scheduling-enabled`、`platform.staff-cleanup-delay-ms`；对应环境变量 `PLATFORM_STAFF_CLEANUP_SCHEDULING_ENABLED`、`PLATFORM_STAFF_CLEANUP_DELAY_MS`）。关闭调度会将待办保留在库中。避免循环 `depends_on`，RBAC 暂不可用由持久化异步重试衔接；账号删除先提交，远程权限清理后完成，仅严格 `cleaned:true` 才移除待办。需保持两服务可达且调度启用以最终完成。清理只删除员工角色关联，不删除角色，也不代表公开员工 CRUD 完成；以上属于补充部署与可靠性契约。

## 平台商品目录（可选覆盖配置）

按 `compose.yaml` → `compose.product.yaml` → `compose.registration.yaml` → `compose.multishop.yaml` → `compose.rbac.yaml` → `compose.catalog.yaml` → `compose.platform.yaml` 顺序叠加，先准备各独立库密码及共享登录服务密钥。catalog 覆盖为 MySQL 设置 `PRODUCT_CATALOG_ENABLED=true`，为 product 设置 `RBAC_URL`、`LEAF_URL`、`LOGIN_SERVICE_TOKEN`；platform 覆盖接通 auth/RBAC 到平台账号服务。平台身份与精确目录权限须经可信 RBAC 流程配置，不创建默认管理员或自动授权。

已有 MySQL 卷先按各原有脚本初始化所需数据库，再停止**所有商品写入方与 Leaf**（包括其他 Leaf 发号调用方），使用完整覆盖组合在 MySQL 容器中依次执行 `/docker-entrypoint-initdb.d/06-init-product-catalog-leaf.sh`、`/docker-entrypoint-initdb.d/08-init-platform-product-leaf.sh`、`/docker-entrypoint-initdb.d/09-init-product-publication-leaf.sh`，随后重启 Leaf/product。命令见[商品部署说明](../backend/services/product/README.md#部署与迁移)。08 增加 `product_brand`（最低水位 5000000、步长 1000），并按平台属性已有 ID 提升 `product_attr`；06 同时覆盖商家属性，两者均保留更高水位、不重置号段。三脚本都要求目录启用标志，否则直接退出、不执行初始化。新卷按文件名顺序运行。product 启动时 Flyway V7–V9 创建平台属性/品牌、分类关联及品牌状态请求去重表。V9 保留按员工/key 记录的首次完整响应，无自动过期；删除品牌不清除重试历史。品牌状态调用须提供合法 `Idempotency-Key`，同一操作重试复用 key，新操作使用新 key，详见商品接口说明。勿删除共享卷，重新初始化前后不可沿用 Leaf 缓存的旧号段。

共用 admin 路径以 `X-Actor-Type: PLATFORM` 选择平台，该补充分域契约仍要求真实平台令牌及独立精确权限；品牌管理直接使用 `/mall4cloud_product/platform/brand`。接口与限制见[平台目录说明](../backend/services/product/README.md#平台商品目录product-db)；此部署不代表商品发布、消费者品牌 API 或前端完成。

## 商家商品录入与编辑

沿用上述商品/目录覆盖文件，SPU/SKU 首次发号前须完成 Leaf 初始化。停所有商品写入方与 Leaf，按 06→08→09 执行后重启。[09-init-product-publication-leaf.sh](../scripts/mysql/init/09-init-product-publication-leaf.sh) 要求 `PRODUCT_CATALOG_ENABLED=true`，按已有最大 ID 以上初始化 `product_spu`/`product_sku`，最低水位 6000000/7000000、步长 1000，不降低更高水位；新卷按文件顺序执行，不能在重新初始化后沿用 Leaf 旧缓存号段。

Flyway V10 增加商品录入字段、属性引用及每 SKU 精确分，同时兼容既有元存储，旧记录新字段保持可空；V11 增加平台基本属性补充 `required` 标记，默认 false、独立于搜索标志，销售属性不得为 true。既有迁移不重写。须经可信 RBAC 流程配置绑定 `POST/GET/PUT /mall4cloud_product/admin/spu` 的商家 `product:spu:create/read/update` 资源、角色及员工关联，不创建默认授权、账号或商品。完整请求/回读及下架商品编辑规则见[商品契约](../backend/services/product/README.md#商家商品录入回读与编辑product-db)。新保存商品按用户确认直接上架，编辑保留状态；SPU 聚合最低价格命名待确认，搜索管理分页、完整发布场景及前端仍未完成。

## 商家商品快捷编辑

沿用商品/目录部署与 `product-db`，无需新增迁移、数据库、Leaf 标签或初始化脚本。经可信 RBAC 流程另行配置商家 `product:spu:update_data`，精确绑定 `PUT /mall4cloud_product/m/spu/update_spu_data`，再关联角色与员工；已有完整编辑权限不自动授予该路径。无默认授权或账号。

接口只修改名称、售价、非递减库存和序号，保留上/下架状态及 SKU 身份。实际方法、局部更新 DTO 与错误码见[快捷编辑契约](../backend/services/product/README.md#商家商品快捷编辑product-db)。本配置不代表搜索管理列表或前端已完成；上下架与违规审核见下文。

## 商品删除

本增量须同时更新 gateway 与 product。网关关闭本地表单解析，保留 DELETE 正文供商品服务拒绝，不能只更新 product。

沿用现有商品/目录及平台身份部署、`product-db`，无需新增迁移、数据库、Leaf 标签或初始化脚本。经可信 RBAC 流程分别配置商家与平台 `product:spu:delete`，精确绑定 `DELETE /mall4cloud_product/admin/spu`，各自关联角色和员工；已有读取、完整编辑或快捷编辑权限不自动授予删除。无默认授权、账号或商品。

默认或 `X-Actor-Type: MERCHANT` 走商家身份，`X-Actor-Type: PLATFORM` 走独立平台身份；请求头不替代真实 Bearer、身份验证和资源授权，身份域之间不回退。平台删除需保持 platform/RBAC/auth 可达并沿用服务密钥配置。请求、归属、硬删除及引用保护见[删除契约](../backend/services/product/README.md#商品删除product-db)。删除保留购物车快照及 ADD 重试记录，不清除共享数据卷；不代表搜索、订单或前端完成；上下架与违规审核见下文。

## 商品上下架与违规审核

沿用商品/目录、商家和平台身份覆盖配置及 `product-db`。启动时 Flyway V13 扩展 `product_spu` 的内容版本与审核元数据；旧记录版本为 1、审核状态为 `CLEAR`，不把既有下架推测为违规。保留既有 V1–V12 迁移，无新数据库、Leaf 标签、发号或初始化脚本。不要手工重写旧状态或伪造原因、归属、申请；旧商品缺少可验证录入元数据时，须经受信运营迁移后才能上架/申请/批准。

启用违规重上架申请及审批前，必须完成 V13 迁移，升级所有商品写入实例，并排空旧实例及其在途写事务。旧版完整编辑和快捷编辑不会递增内容版本；存在待审申请时，禁止混用新旧写入实例或回滚至旧版商品写入服务。

通过可信 RBAC 流程分别绑定商家/平台 `product:spu:status:read` → `GET /mall4cloud_product/m/spu/prod_status`、`product:spu:status` → 同路径 `PUT`；另配商家 `product:spu:relisting:apply` → `POST /mall4cloud_product/m/spu/relisting_application`，平台 `product:spu:relisting:review` → `PUT /mall4cloud_product/platform/spu/relisting_review`。各域独立关联角色和员工，既有商品读取/编辑/删除不自动获得这些权限，不生成默认账号或授权。申请限定商家域，审批必须显式 `X-Actor-Type: PLATFORM` 并携带真实平台 Bearer；保持 platform/RBAC/auth 可达及现有密钥配置。

完整/快捷编辑每次成功保存均增加内容版本；待审期间编辑使旧申请过期。审批批准后上架，拒绝保留违规原因且保存新版本后可再申请，是用户确认的补充规则，具体版本、重复调用与目录校验见[生命周期契约](../backend/services/product/README.md#商品上下架与违规重新上架审核product-db)。分类下架保留审核元数据，恢复分类不自动恢复商品。此部署不代表搜索、SPU 聚合价格、订单支付或前端完成。

## SKU 库存锁定

在 `compose.yaml` 上叠加 `compose.product.yaml`，同步部署 product 和 gateway。启用 `product-db` 后，Flyway V14 为原有规格增加默认值为 0 的锁定量，并创建按订单号保存的预占记录。升级前备份商品库，暂停旧版商品写入进程。旧版本不识别锁定量，不能混用。

在私有环境中为 product 与 order 配置相同的 `ORDER_SERVICE_TOKEN`，使用独立的至少 32 位随机字母数字串。不要提交真实值或复用登录密钥。未配置时写入返回 503。订单服务应在受保护的服务网络内直连 product，网关会移除 `X-Order-Service-Token`。会员查询依赖 user 的会话验证。库存回收任务默认开启，使用数据库时间，无需依赖订单服务在线。[接口约定](../backend/services/product/README.md#sku-库存锁定product-db)中的订单调用还需订单模块接入。

## 会员购物车基础

购物车沿用 `product-db`，Flyway V12 持久化会员锁、购物项及 ADD 幂等记录。内部购物项 ID 不需要新数据库、Leaf 标签或发号初始化脚本。沿用商品/目录覆盖文件，并为 Compose 中的 product 配置 `USER_URL=http://user:9105`（直启默认 `http://localhost:9105`）。user 的既有本人资料接口负责通过 auth 校验会话及会员当前启用状态；需保持 user/auth/数据库/Redis 可达并沿用登录密钥配置。product 携带会员 Bearer 访问本人接口，不读取 user 数据库，也不信任客户端会员 ID 头。

不创建默认购物车数据；展示快照不通过商品/SKU 外键阻挡商家修改。ADD 必须提供合法 `Idempotency-Key`，同请求重试复用、新加购意图换新 key。配送、选中、失效项及原价报价规则见[购物车契约](../backend/services/product/README.md#会员购物车基础与-sku-原价报价product-db)。购物车报价不创建订单，不代表促销、运费、积分或完整结算已实现。
