# 商品与购物车（product-service）

**简体中文** | [English](README.en.md)

职责：商品详情、SPU/SKU、属性、品牌、分类、库存锁定、购物车及金额计算。结算进入确认订单后由 order 负责；商品评价接口待补充。

设计接口前缀：`/mall4cloud_product`。接口表中的代表路径或路径族：a/shop_cart、admin/spu、admin/attr、admin/category。商家分类/销售属性及平台属性/品牌/分类后端已实现；商家商品录入/管理回读/编辑见下文；会员购物车及原价报价见下文；商品管理列表仍待实现。

- IDEA 入口：`com.nwpu.taobay.product.ProductApplication`。
- 默认端口：9114；可通过 `SERVER_PORT` 修改。
- 已实现：健康检查、商品详情查询、商家分类及销售属性管理、平台商品目录管理、商家商品录入/编辑、快捷编辑、商品删除、上下架与违规审核、会员购物车和 SKU 库存锁定。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/product -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。


## 商品详情查询（用户端 #43）

`GET /mall4cloud_product/ua/spu/prod_info?spuId=1001` 支持访客访问。`spuId` 是正整数商品款式 ID。响应为 JSON，包含字符串 `spuId`、名称 `name`、描述 `description`、图片 `images`（主图 `main`、详情图 `details`、缩略图 `thumbnails`）和规格列表 `skus`。每个 SKU 包含字符串 `skuId`、规格 `specs`、以人民币元为单位的 `price` 和可用库存 `availableStock`。

有效且已上架的商品返回 `200`。缺少 ID、格式无效或 ID 小于 1 返回 `400`。商品不存在或已下架返回 `404`。库存为零的规格仍可展示。上述方法、字段和状态码是第一版的接口约定。

### 使用 MySQL

`product-db` 运行配置启用独立的 `taobay_product` 数据库。Flyway 在启动时创建商品款式和规格表。接口读取已上架商品及其规格，以 SKU 为单位返回当前价格和可用库存。新库为空；商家商品录入见下文，评价、收藏和促销暂待实现。

在 `deploy/.env` 增加 `PRODUCT_DB_PASSWORD`，使用独立的至少 24 位字母和数字。沿用现有 MySQL 的账号和数据卷。从仓库根目录运行：

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am package
$composeArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.product.yaml')
docker compose @composeArgs up -d --wait mysql
docker compose @composeArgs exec -T mysql bash /docker-entrypoint-initdb.d/02-create-product.sh
docker compose @composeArgs up -d --build --wait product
```

已有 MySQL 数据卷需要显式执行上面的初始化脚本。它可重复运行，保留已建账号的密码。启用数据库后，可以用 `curl.exe http://localhost:9114/actuator/health` 检查服务和数据库连接。商品尚未录入时，按 ID 查询返回 `404`。

数据库集成测试会用 Testcontainers 启动临时 MySQL 并载入测试商品。启动 Docker 后运行 `.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am test`，无需启动 Compose 或加载 `.env`。

### 本地演示

直接运行 JAR 时，可以开启内存示例数据。示例图片使用占位地址。从仓库根目录运行：

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am package
java -jar backend/services/product/target/product-service-0.0.1-SNAPSHOT.jar --server.port=9116 --taobay.product.demo-data=true
```

在另一个终端运行 `curl.exe -i "http://localhost:9116/mall4cloud_product/ua/spu/prod_info?spuId=1001"` 验证。`9999` 是不存在的商品。

## 商家分类与销售属性（product-db）

依据[需求 §3.4.3–4（第 53–59 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=53)、[设计 §3.4.4–5（第 61–62 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=61)、接口表 §4.2.1、§5.2/5.4.2 及安全设计 §7。下述为已实现后端契约，不代表商品发布完成；平台分类需求另见需求 §3.5.6 和设计 §3.5.7。

两份 PDF 未逐项指定 HTTP 方法、DTO、JSON 字段、状态码、数据库表名或 Leaf 标签。以下方法与字段、`product_category` / `product_shop_attr` / 审计和锁表、平台 `shopId=0`、ID 字符串及锁定方式均是为实现原场景补充的契约，不能当作 PDF 原文。

### 身份与权限

本节商家 HTTP 接口要求商家 `Authorization: Bearer <token>`。product 通过 Feign 调用 RBAC 的 `/internal/merchant-permissions/check`，同时发送独立登录服务密钥、令牌、权限码和实际服务端方法/路径；RBAC 实时校验商家会话及权限。返回的员工、店铺和凭据版本必须为正整数字符串。缺少 Bearer 或无效会话返回 401，权限拒绝 403，缺少服务密钥、畸形授权结果或依赖故障 503。业务查询和变更始终使用可信返回的 `shopId`，不接受客户端指定其他店铺。商家角色本身不授予操作权限；须通过既有 RBAC 配置资源、角色与员工关联。

分类权限码为 `product:category:read/list/platform-list/children/create/update/delete/status`，销售属性为 `product:attr:read/page/list/create/update/delete`，其中 `read` 为单条查询，分类 `list/platform-list/children` 依次对应店铺树、平台树、父级分页，属性 `page/list` 对应分页和店铺列表。各编码分别绑定下表中的实际方法及完整路径。具体方法/路径与权限码须匹配，不能只创建一个同名按钮。目录写入按店铺在同一 MySQL 事务中串行执行，并记录操作员工、店铺、动作、目标、时间及内容；审计失败回滚业务写入。平台预置使用独立平台锁和审计，不开放匿名写入口。

### 分类接口

以下路径均在 `/mall4cloud_product/admin/category` 下：

| 方法与后缀 | 请求及结果 |
|---|---|
| `GET /shop_categories` | 当前店铺完整树，节点 `{category,children}` |
| `GET /platform_categories` | 平台完整分类树，只读 |
| `GET /get_list_by_parent_id` | `parentId` 默认 `"0"`；`scope=SHOP`（默认）或 `PLATFORM`；`page=1`、`size=10`，size 支持 1–100；返回 `{records,total,page,size}` |
| `GET` 基础路径 | `categoryId` 查询参数；只查当前店铺 |
| `POST` 基础路径 | `{parentId,name,image,icon,sortOrder}`，返回创建的分类；ID 由 Leaf 发号 |
| `PUT` 基础路径 | 同创建字段，加字符串 `categoryId`；返回更新后的分类 |
| `DELETE` 基础路径 | `categoryId` 查询参数；成功 200 空正文 |
| `PUT /category_enable_or_disable` | `{categoryId,status}`，status 为整数 0/1；返回更新后的分类 |

分类返回 `categoryId`、`shopId`、`parentId`（根为 `"0"`）、`name`、`image`、`icon`、`sortOrder`、`status`、`level`、字符串数组 `path` 及 `effectiveStatus`。名称必填且最多 255 个 Unicode 字符，图片必填，图标可选，图片/图标地址各最多 2048 个字符；排序非负、默认 1。同级按排序及 ID 排序。根 level=0，子节点为父节点+1，路径包含本节点。新分类 status=1；普通编辑拒绝 `status`，状态只走专门接口。创建/编辑还拒绝 `shopId`、`scope`、`level`、`path`、`effectiveStatus`，创建拒绝传入 `categoryId`。

父节点必须属于同一店铺或同一平台域，拒绝自环及移动到后代；有子节点的分类暂不允许改变父节点（409），避免留下错误子孙路径。删除存在子节点或被商品引用的分类返回 409。跨店铺访问或目标不存在返回 404；格式/长度/分页错误返回 400。类别层数按商家需求支持多级；为保证树响应可序列化，补充技术上限为 32 层（level 0–31），创建和移动均校验；平台预置最多三级。`effectiveStatus` 是补充字段：本节点或祖先下架时为 0，子节点自己的 `status` 不被批量改写。

分类下架在同一事务中把当前分类及后代分类下已绑定商品的 `published` 设为 false，并记录影响数量；把商品分类移动到已下架祖先下同样下架对应商品。分类重新上架不自动恢复商品，需要后续商品操作/审核流程决定。该恢复策略、有子节点拒绝移动以及被引用时拒绝删除属于保守实现约定，原文未逐项规定。旧商品没有明确店铺/分类归属时不会被推测绑定。`ProductCategories.provisionPlatform` 提供可信 Java 预置入口，调用方负责平台操作员认证授权；平台身份基础见 auth/platform 服务说明，平台分类 HTTP CRUD 见下方平台目录说明，商家不能借此修改平台目录。

### 店铺销售属性接口

以下路径均在 `/mall4cloud_product/admin/attr` 下，当前仅处理店铺销售属性：

| 方法与后缀 | 请求及结果 |
|---|---|
| `GET /page` | 可选 `name` 包含查询；`page=1`、`size=10`（1–100）；返回 `{records,total,page,size}` |
| `GET /get_shop_attrs` | 当前店铺销售属性数组 |
| `GET` 基础路径 | 字符串 `attrId` 查询参数；返回单个属性 |
| `POST` 基础路径 | `{"name":"颜色","description":"商品颜色","values":["红","蓝"]}`；返回 `{"attrId":"..."}` |
| `PUT` 基础路径 | 同创建字段，加字符串 `attrId`；成功 200 空正文 |
| `DELETE` 基础路径 | 字符串 `attrId` 查询参数；成功 200 空正文 |

属性返回 `attrId`、`shopId`、`attrType:0`、`name`、`description`、有序 `values`、`createdAt`、`updatedAt`。名称必填最多 20 个 Unicode 字符，描述可省略为空串、最多 30 个字符，至少一个非空属性值，每个值最多 20 个字符。重复值先移除旧位置再追加，与商家需求一致；本店属性名称区分大小写且唯一，重复名称返回 409（此唯一作用域为补充契约）。请求拒绝未知字段、重复或未知查询参数，不能通过 `shopId`、`attrType`、分类绑定等字段提升权限；格式错误 400、跨店铺/不存在 404、数据库故障 503。

平台属性与分类查询现见下方独立平台目录说明。商品引用的销售属性禁止删除，既有商品保留属性快照，见下方录入说明。

### 部署与迁移

`product-db` 新增 Flyway V4–V6，保留 V1–V3 不变。V4 给既有 SPU 增加可空店铺/平台分类/店铺分类列，旧数据保留空归属；新增目录锁与审计表。V5/V6 分别建立分类和独立店铺销售属性表。公开详情路径、返回价格单位（元）、既有 SKU 价格字段均不变。

可选 [compose.catalog.yaml](../../../deploy/compose.catalog.yaml) 叠加在 `compose.yaml` → `compose.product.yaml` → `compose.registration.yaml` → `compose.multishop.yaml` → `compose.rbac.yaml` **之后**；它显式给 product 配置 `LOGIN_SERVICE_TOKEN`、`RBAC_URL=http://rbac:9102` 和 `LEAF_URL=http://leaf:9115`，启用目录 Leaf 初始化标志。默认部署不自动接入原有 Redis/RBAC/Leaf，也不会默认授予目录权限。先按各覆盖文件准备独立数据库密码及登录密钥、完成基础数据库和 Leaf 初始化。

新增 [06-init-product-catalog-leaf.sh](../../../scripts/mysql/init/06-init-product-catalog-leaf.sh) 维护 `product_category`、`product_attr` 两个 Leaf 标签。**已有环境执行前，停止商品所有写入进程及 Leaf（包括使用 Leaf 发号的其他写入方），初始化后重启 Leaf 与 product。** 脚本按 `max(现有业务最大 ID+1, 默认起点)` 初始化，用 `GREATEST` 保留更高的已有号段水位；起点分别为 3000000/4000000，步长 1000，均为本地补充参数。备份恢复必须同时核对目录业务 ID 与 Leaf 水位，确保水位高于已发放 ID；不可删除、重置号段或沿用仍缓存旧号段的 Leaf 进程。

[08-init-platform-product-leaf.sh](../../../scripts/mysql/init/08-init-platform-product-leaf.sh) 必须在 **06 之后**执行，并启用 `PRODUCT_CATALOG_ENABLED=true`。它把 `product_brand` 水位初始化到既有品牌最大 ID 以上（最低 5000000、步长 1000），并按平台属性最大 ID 提升共用 `product_attr` 水位，保留 06 根据商家属性建立的更高水位。已有环境首次平台发号前必须执行两脚本，并先停所有商品写入方及 Leaf；新库按文件名顺序执行。下方命令处理目录发号；部署平台/auth/RBAC 时，还须准备独立平台库及密钥并追加 `compose.platform.yaml`。

```powershell
$catalogArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.product.yaml', '-f', 'deploy/compose.registration.yaml', '-f', 'deploy/compose.multishop.yaml', '-f', 'deploy/compose.rbac.yaml', '-f', 'deploy/compose.catalog.yaml')
docker compose @catalogArgs config --quiet
docker compose @catalogArgs stop product leaf
docker compose @catalogArgs up -d --wait mysql
docker compose @catalogArgs exec -T mysql bash /docker-entrypoint-initdb.d/06-init-product-catalog-leaf.sh
docker compose @catalogArgs exec -T mysql bash /docker-entrypoint-initdb.d/08-init-platform-product-leaf.sh
docker compose @catalogArgs exec -T mysql bash /docker-entrypoint-initdb.d/09-init-product-publication-leaf.sh
docker compose @catalogArgs up -d --build leaf product
```

首次发号或写入之前必须完成上述初始化；脚本不会创建默认商家、角色或目录数据。商家登录/授权及 RBAC 基础部署参见相应服务 README。使用 JDK 17 或 21 及可用的 Docker 兼容运行时，从仓库根目录执行 `sh backend/mvnw -f backend/pom.xml -pl services/product -am test` 验证商品模块；提交前执行全后端 `verify`。数据库及依赖测试使用隔离环境，具体执行范围见[测试说明](../../../tests/README.md)，运行结果记录在对应 PR/CI。

商家商品录入、管理详情与编辑见下文；商品管理列表及聚合最低价格仍待实现；上下架与违规审核见下文。新商品保存直接上架是用户确认的补充规则，不是 PDF 明文。

## 平台商品目录（product-db）

依据[需求 §3.5.4–6（第 80–90 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=80)、[设计 §3.5.5–7（第 73–75 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=73)及平台接口表 §4.2.2。本增量提供平台属性、品牌和分类后端；不代表商品发布或前端完成。以下 HTTP 方法、DTO、状态码、表名、权限码、默认值与分域方式中未由原文规定的部分，均为补充实现契约。

### 平台身份与共享路径

共享的 `/admin/attr`、`/admin/category` 及 `/admin/brand/get_brand_by_category_id` 使用 `X-Actor-Type: PLATFORM` 显式选择平台域；缺省或 `MERCHANT` 保持商家行为，其余值返回 400。此头只选择认证流程，不提供身份或权限。平台请求仍须携带真实平台 Bearer 令牌，product 通过独立 `/internal/platform-permissions/check` 实时校验令牌及精确权限码、方法、路径；身份仅含字符串 `staffId`、`credentialVersion`，不接受 `shopId`。商品目录数据的 `shopId:"0"` 是存储作用域，不是平台身份。品牌 `/platform/brand` 路径直接要求平台身份，无需该选择头。缺令牌/无效会话 401、无权限 403、畸形授权结果或依赖故障 503；切换头不能把商家或会员令牌提升为平台权限。

平台资源须在独立平台 RBAC 中配置：分类沿用 `product:category:read/list/platform-list/children/create/update/delete/status`，属性沿用 `product:attr:read/page/list/create/update/delete` 并增加 `product:attr:category-list`，品牌为 `product:brand:read/page/create/update/delete/status/category-list`。相同编码在不同身份域分别授权，每项绑定实际方法和完整路径，无默认角色或自动授权。平台变更在全局目录锁和 MySQL 事务中记录真实平台操作员审计；审计失败回滚。

### 平台分类

使用上方分类表的 GET/POST/PUT/DELETE 及状态路径和字段；平台基础路径只操作全局分类。`GET /platform_categories` 返回平台树；`GET /shop_categories` 在平台域必须显式传正整数字符串 `shopId`，只查询该店铺树；商家域拒绝此参数。`GET /get_list_by_parent_id` 在平台域默认查询全局，`scope` 只能省略或为 `PLATFORM`；商家既有 `SHOP`/`PLATFORM` 只读行为保留。

平台分类创建和更新均限制三级（level 0–2），父级、层级、路径和有效状态由服务计算。名称必填最多 255 个 Unicode 码点、图片必填、图标可选、排序默认 1 且非负。有子节点时拒绝改变父节点；存在子类、SPU 的 `platform_category_id`、平台属性或品牌引用时删除返回 409。下架分类或移动到下架祖先下时，根据 `platform_category_id` 下架所有店铺中绑定本分类及后代的商品；重新启用不自动恢复商品。保守删除/移动和恢复策略属于补充契约。

### 平台属性

`/admin/attr` 的 GET/POST/PUT/DELETE 与 `/page` 采用平台域后访问独立平台属性表。创建字段为 `{name,description,attrType,searchType,values,categoryIds,required}`，更新增加字符串 `attrId`；创建返回 `{attrId}`，更新/删除成功为空正文。查询返回这些字段以及 `attrId`、`shopId:"0"`、`createdAt`、`updatedAt`；分页及名称包含查询与商家表一致。

名称必填最多 20 个 Unicode 码点，描述可选最多 30，`attrType` 缺省 1（基本）、0 为销售；`searchType` 缺省 0，允许 0/1，销售类型不能设置为 1。基本属性至少关联一个真实平台分类；仅基本属性且需要搜索时，强制至少一个属性值。每个已提交值必需非空且最多 20 个码点；重复值返回 400，保留旧记录，区别于商家销售属性的去重追加。分类 ID 去重，不能关联店铺分类；这些默认值、后端重复值处理及字段约定是补充契约。

`GET /admin/attr/get_attrs_by_category_id?categoryId=...&attrType=1` 返回指定平台分类绑定的属性，`attrType` 可为 0/1、缺省 1，商家和平台分别验证 `product:attr:category-list`。平台 `GET /admin/attr/get_shop_attrs?shopId=...` 要求显式正整数店铺 ID 及平台 `product:attr:list` 权限，只读店铺销售属性；商家仍只能读取自身且拒绝 `shopId`。商品引用的属性禁止删除，属性编辑不改写商品快照，商品编辑时重新校验。

补充布尔字段 `required` 默认 false，出现在平台属性及按分类查询结果中，仅基本属性可为 true；完整 PUT 省略时重置 false，与 `searchType` 独立。

### 品牌

以下路径在 `/mall4cloud_product/platform/brand` 下，仅允许平台身份：

| 方法与后缀 | 请求及结果 |
|---|---|
| `GET /page` | `page=1`、`size=10`（1–100），返回 `{records,total,page,size}`，按排序及 ID 排列 |
| `GET` 基础路径 | 字符串 `brandId`，返回品牌详情 |
| `POST` 基础路径 | `{name,description,logo,firstLetter,sortOrder,categoryIds}`，返回 `{brandId}` |
| `PUT` 基础路径 | 创建字段加字符串 `brandId`，成功为空正文 |
| `DELETE` 基础路径 | 字符串 `brandId`，成功为空正文 |
| `PUT /update_brand_status` | 必填请求头 `Idempotency-Key`，正文仅 `{brandId}`，服务在 0/1 之间切换并返回品牌；拒绝客户端 `status` |

仅品牌状态接口要求 `Idempotency-Key`，格式为 `[A-Za-z0-9._:-]{1,128}`，缺失或非法返回 400。按当前状态自动切换遵循 PDF，持久化请求去重属于补充重试契约。每次新操作使用新 key，丢失响应重试时复用原 key。同一平台员工、同一 key、同一品牌返回首次持久化的完整 Brand 快照，不再次切换或写审计，即使品牌之后被编辑、切换或删除；同一员工/key 改用于其他品牌返回 409。状态、审计与去重快照在同一事务提交，事务失败可用原 key 重试。记录不自动过期；重放仍须通过当前平台身份和权限校验。

品牌名称及 logo 必填，原文没有名称长度上限，不增加业务上限，LONGTEXT 仍有物理容量；描述可选最多 30 个 Unicode 码点，首字母严格单个大写 A–Z，排序缺省 0 且非负，关联平台分类可空、多选去重。新品牌默认 status=1 属补充约定，普通编辑不改变状态。品牌返回上述字段及字符串 `brandId`、整数 `status`、创建和更新时间。`GET /mall4cloud_product/admin/brand/get_brand_by_category_id?categoryId=...` 在独立商家/平台权限校验后，返回该平台分类直接绑定的已上架品牌，按排序和 ID 排列；不推断祖先绑定。已接入商品品牌引用与删除保护；尚未新增消费者 `/ua/brand` API 或图片上传；品牌下架不声称级联下架商品。

### 本增量迁移与验证边界

平台属性与品牌读取完成主记录查询后，按每批最多 500 条批量加载分类关联，保持记录顺序及关联顺序（属性按关联排序/分类 ID，品牌按分类 ID）。

Flyway V7 创建 `product_platform_attr` 及分类关联，V8 创建 `product_brand` 及分类关联；V9（`V9__brand_status_idempotency.sql`）创建 `product_brand_status_request`，以 `(staff_id,request_key)` 为主键保存首次完整响应，不设置品牌外键，避免删除品牌清除重试历史。已发布 V1–V8 迁移保持不变。品牌业务 ID 使用 Leaf `product_brand`；平台与商家属性共用 `product_attr` 发号标签、分表保存。部署还需叠加 `compose.platform.yaml` 并初始化平台身份及权限，见部署说明。平台目录测试覆盖数据库规则、身份分域、HTTP 契约及审计边界，执行方式见[测试说明](../../../tests/README.md#平台商品目录验证)。

## 商家商品录入、回读与编辑（product-db）

依据[需求 §3.4.5–6（第 60–64 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=60)、[设计 §3.4.6–7（第 63–65 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=63)及商户接口表 #43、#47–48。本增量提供录入、管理详情回读和完整编辑的后端契约，尚不构成整个发布场景或交易主线完成。HTTP 方法、DTO、状态码、精确金额表示、引用与并发策略，以及下述原文未逐项规定的绑定/组合/容量限制，均为补充实现契约。

### 接口与身份

路径为 `/mall4cloud_product/admin/spu`，要求真实商家 Bearer 令牌，经 RBAC 实时验证 `product:spu:create/read/update` 与实际 `POST/GET/PUT`、完整路径。店铺取已验证身份，不接受客户端指定归属，平台或会员令牌不能作为商家身份。

| 方法 | 请求及结果 |
|---|---|
| `POST` | 完整商品正文；成功返回字符串 `{spuId}`，新商品成功保存即上架（用户已确认的补充规则） |
| `GET` | 正整数字符串 `spuId` 查询参数；仅返回本店商品管理详情，包含已下架商品 |
| `PUT` | 完整商品正文增加字符串 `spuId`；完整替换可编辑信息，保留原上/下架状态；200 空正文 |

商品正文包含 `name`、`sellingPoints`、`platformCategoryId`、`shopCategoryId`、可选 `brandId`、可空 `sortOrder`、`mainImage`、有序 `carouselImages`、可选富文本 `description`、`basicAttributes`、`salesAttributes`、`skus`。所有业务 ID 使用正整数字符串。标题、卖点、主图和两类分类必填，轮播图必需 1–9 张；排序可空，非空限制 0–32767（非负下限为补充约定）。文本不增加原文没有的业务字数限制，仍受数据库物理容量约束。图片上传和富文本编辑器不在本增量中。

`basicAttributes` 为 `[{attrId,value}]`：属性必须是所选平台分类直接绑定的基本属性；值允许手工填写，同一属性不得重复。所有标记 `required:true` 的基本属性都须提交非空值。`salesAttributes` 为 `[{attrId,values:[{value,image}]}]`，最多两个轴；可引用本店销售属性或所选平台分类直接绑定的平台销售属性，值须来自对应属性目录，轴与选中值不能重复，轴名称不能冲突，仅第一个轴的值允许可选图片。严格目录绑定、来源区分及重复处理属于补充契约。

`skus` 至少一条，每条为 `{skuId?,specs,price,marketPrice?,stock}`；`specs` 以销售属性 ID 为键、选中值为值，必须精确匹配已选轴，不能重复组合，允许仅提交部分笛卡尔组合；无销售轴时必须且仅能有一个空 `specs` 的 SKU。价格以 JSON 数字、元单位输入（不接受字符串价格），售价必需大于 0，市场价可空、非空非负，必须能精确转为整数分且在有符号 64 位范围内，禁止舍入；库存为非负 32 位整数，总库存按 SKU 求和并校验 64 位溢出。每 SKU 售价、市场价分别保存为分，**暂不定义 SPU 聚合最低价格字段**：原文把最低销售价称为“商品市场价”，命名冲突待确认，不能擅自改成确定规则。

创建不接受客户端 SKU ID，SPU/SKU 由 Leaf 发号。规格组合身份同时包含属性来源、属性 ID 与值；同 ID 从平台属性切换为商家属性属于新组合。编辑已有规格组合须沿用原 SKU ID，旧 ID 不允许换成其他组合且库存不得减少；真正更换组合可删除旧组合并为新组合省略 ID，由服务分配。遗漏旧 SKU 表示删除，保留 ID 更新原行；遇不可删除的 SKU 引用返回 409。不能用其他商品或店铺的 SKU ID。完整编辑保留上架状态，不能借编辑重新上架违规下架商品。

请求拒绝未知字段、重复 JSON 键、尾随 JSON 及未知/重复查询参数；客户端不能写 `shopId`、`published` 或汇总库存。格式/目录绑定错误 400，无效身份 401，无权限 403，跨店铺或不存在商品/SKU 404，引用冲突 409，授权/Leaf/数据库故障 503。

### 管理回读、引用与并发

管理详情返回正文信息、字符串 `spuId`/`shopId`、布尔 `published`、字符串 `totalStock`、基本属性 `{attrId,name,value}` 及销售轴 `{attrId,source,name,values}` 快照。管理 SKU 返回 `skuId`、以属性 ID 为键的 `specs`、元 `price`/可空 `marketPrice`、字符串 `priceFen`/可空 `marketPriceFen` 和整数 `stock`；大整数分与汇总库存用字符串避免 JavaScript 精度损失。旧数据的新字段可空，不推测店铺归属。已有明确店铺归属的旧商品若缺少 `basic_attributes` 或 `sales_attributes` 任一快照，管理 GET/PUT 返回 409，要求运营显式迁移；快照与 SKU 规格键或可选值不一致也返回 409。不猜测属性 ID，也不静默丢弃旧规格。公共详情仍保留旧元价格和以名称为键的规格。现有公开详情 DTO、元价格和路径保持兼容，新商品上架后可由既有详情接口查询。主图映射到 `images.main`，有序轮播到 `images.thumbnails`，富文本到 `description`，`detail_images` 保持空数组、不从富文本推断；公开 SKU 的 `specs` 仍以属性名为键。

写入在全局目录锁→本店锁的固定顺序及同一 MySQL 事务内进行。创建及仍上架商品的编辑要求分类含祖先、所填品牌启用；已下架商品可保留禁用但仍存在且归属/关联正确的分类品牌修改资料，编辑后仍下架。品牌可不填，填写时须直接绑定所选平台分类。商品、SKU、属性快照/引用及操作员审计共同提交，审计失败回滚。已有商品引用的品牌、平台属性或本店销售属性不允许删除（409）；目录编辑不改写商品既有快照，商品再次完整编辑按当前目录重校验。分类下架与商品录入共用锁，避免并发插入漏过下架。

### 迁移、初始化与范围

Flyway V10 增加卖点、品牌/排序、总库存、属性快照与引用，扩展文本和旧元价格容量，并增加精确分字段；旧记录新增字段保持可空，不猜测归属或补造精确分。V11 为平台属性增加布尔 `required`（存储 `required_flag`），默认 false，仅基本属性可为 true；它是实现原文“重要属性”所补充的标记，与搜索标志独立，完整 PUT 省略时恢复 false。

[09-init-product-publication-leaf.sh](../../../scripts/mysql/init/09-init-product-publication-leaf.sh) 在 `PRODUCT_CATALOG_ENABLED=true` 时初始化 `product_spu`/`product_sku` 标签，按既有最大 ID+1、最低 6000000/7000000、步长 1000 保留更高水位。已有环境先停所有商品写入方及 Leaf，按 06→08→09 初始化后重启，不能保留缓存旧号段的 Leaf。脚本不创建示例商品或权限。

本增量不含 SPU 聚合最低价格、search 商品管理分页、前端或图片上传。商品管理列表仍属于 `/mall4cloud_search/m/search/page`，不新增 `/spu/page`。验证命令见[测试说明](../../../tests/README.md)。

## 商家商品快捷编辑（product-db）

依据[需求 §3.4.5（第 61 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=61)、[设计 §3.4.6（第 63 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=63)及商户接口表 #46（设计第 95 页），沿用原路径 `PUT /mall4cloud_product/m/spu/update_spu_data`。HTTP 方法、局部更新 DTO、权限和错误码是补充实现契约；名称、逐规格售价/库存和序号的业务约束来自需求原文。

要求真实商家 Bearer，RBAC 实时验证 `product:spu:update_data` 与上述精确方法/路径。店铺取已验证身份，不接受客户端店铺或操作员标识；平台和会员令牌不能替代商家令牌。

正文为 `{spuId,name?,sortOrder?,skus?:[{skuId,price?,stock?}]}`：ID 是正整数字符串，至少提交一项修改；省略字段保持不变，显式 `null` 不合法。名称非空；序号为 0–32767 整数，沿用完整编辑的补充范围。SKU 数组非空且 ID 不重复，只修改本商品现有 SKU；每项至少提交售价或库存，允许仅提交部分 SKU。售价以 JSON 数字、元为单位输入，必须大于 0、可精确转为有符号 64 位整数分，拒绝舍入；库存为非负 32 位整数，且不得小于锁定后读取的当前库存。涉及库存时按全部现有 SKU 重算总库存并检查溢出。成功返回 204 空正文，所有响应 `Cache-Control: no-store`。

实时鉴权先于正文解析，空正文亦先鉴权。拒绝查询参数、未知字段、重复 JSON 键、尾随 JSON、隐式类型转换及空更新。格式错误 400，身份无效 401，无权限 403，不存在/跨店商品或 SKU 404，库存减少及旧商品属性快照不完整等管理冲突 409，授权、数据库或事务基础设施故障 503。快捷编辑沿用管理回读的旧数据显式迁移边界，不猜测缺失属性或 SKU 规格。

事务使用 `READ_COMMITTED`，按全局目录锁→本店锁顺序读取当前数据，先核对所有 SKU 归属，再校验库存，避免数组顺序影响 404/409；全部校验完成后写入；商品/SKU 与 `SPU_QUICK_UPDATE` 审计原子提交，审计失败回滚。保留 SKU 身份、规格、市场价、属性引用及上/下架状态；不重校验或重写未提交的目录快照。购物车下一次读取使用修改后的实时价格和库存。本增量无新迁移、Leaf 标签或发号调用，不定义 SPU 聚合最低价格，不实现搜索分页，亦不接入前端；上下架与违规审核见下文。部署授权见[部署说明](../../../deploy/README.md#商家商品快捷编辑)，验证见[测试说明](../../../tests/README.md#商家商品快捷编辑验证)。

## 商品删除（product-db）

依据[需求商户 §3.4.5（第 62 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=62)、[需求平台 §3.5.7（第 91–93 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=91)、[设计 §3.4.6（第 63 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=63)，以及商户接口 #44、平台接口 #63（设计第 95、103 页），保留原路径 `/mall4cloud_product/admin/spu`。单商品删除来自原文；下述 HTTP 方法、身份分域、请求、硬删除、引用保护与错误码属于补充实现契约。

`DELETE /mall4cloud_product/admin/spu?spuId=...` 只接受一个 `spuId` 查询参数，值为规范正整数字符串且在有符号 64 位范围内；拒绝未知/重复参数及任何正文（包括空白或 JSON）。实时鉴权先于参数及正文校验；直接检查原始请求及正文边界，拒绝被表单过滤器消费过的正文。网关关闭本地表单解析以保留正文，须与商品服务同步部署。成功返回 204 空正文，所有响应 `Cache-Control: no-store`；无需 `Idempotency-Key`，成功后的重复删除返回 404，不重复写审计。

未传 `X-Actor-Type` 或明确传 `MERCHANT` 时使用真实商家 Bearer，`PLATFORM` 使用真实平台 Bearer；各身份域分别实时验证 `product:spu:delete` 与精确 `DELETE`、完整路径。选择头不授予权限，也不在身份域间回退；会员令牌不可代替员工。店铺与操作员来自已验证身份，不接受客户端指定。商家仅可删除本店商品；平台可跨店删除，也可删除归属未知的旧商品。删除不要求先下架。已明确归属的旧商品即使缺少录入属性快照仍可删除，不为删除补造或解释旧快照；归属未知的旧商品对商家返回 404。

事务采用 `READ_COMMITTED`，固定全局目录锁→实际店铺锁顺序，锁后重新读取归属和 SKU；无归属旧商品只持全局锁。一次事务删除该商品的属性引用、全部 SKU 与 SPU，并写入 `SPU_DELETE` 审计，保留目标店铺及 SKU ID；平台审计使用真实平台员工并在详情记录目标归属。审计失败回滚全部删除。商品或 SKU 的外键引用阻止删除时返回 409 并整体回滚；不删除订单、购物车、ADD 幂等记录或分类/品牌/属性定义。商品删除释放其自身目录引用，不影响其他商品引用。

删除后公开详情返回 404。购物项保留快照、选中状态、数量及配送方式，下一次读取标为 `PRODUCT_MISSING`，选中报价返回 409；原 ADD 请求重放仍返回首次响应，不重建购物项。格式错误 400，无效/错误身份域 401，无权限 403，不存在/跨店商品 404，引用冲突 409，鉴权、数据库或事务故障 503。沿用现有迁移及 Leaf 配置，无新增发号调用。本增量不实现搜索列表、订单或前端；上下架与违规审核见下文。授权配置见[部署说明](../../../deploy/README.md#商品删除)，验证见[测试说明](../../../tests/README.md#商品删除验证)。

## 商品上下架与违规重新上架审核（product-db）

依据[需求 §3.4.5（第 60–62 页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=60)、[设计 §3.4.6（第 63 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=63)、[平台设计 §3.5.8（第 76 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=76)及商户 #45、平台 #64，共用原路径 `/mall4cloud_product/m/spu/prod_status`（需求第 119/126 页、设计第 95/103 页）。原文要求单商品上下架、查看违规下架原因及提交上架申请；**平台管理员审批、批准后重新上架、拒绝保留原下架原因且商家修改后可再申请，是用户确认的补充规则**。下述 HTTP、DTO、状态、版本、重试与存储均是补充实现契约；列表筛选的 0/1/2/3 不是持久化生命周期编码。

### 路径、身份与响应

共用状态路径使用现有 `X-Actor-Type`：缺省或 `MERCHANT` 验证真实商家 Bearer，仅操作本店；`PLATFORM` 验证独立平台 Bearer。各域实时校验精确权限、方法及完整路径，不回退身份域、不接受客户端店铺或员工标识；会员及公开接口不能读取审核信息。

| 方法、路径及权限 | 请求与结果 |
|---|---|
| `GET /mall4cloud_product/m/spu/prod_status`；`product:spu:status:read` | 仅一个规范正整数字符串查询 `spuId`，无正文；返回状态详情 |
| `PUT /mall4cloud_product/m/spu/prod_status`；`product:spu:status` | `{spuId,status:"PUBLISHED"\|"UNPUBLISHED"\|"VIOLATION",reason?}`；商家只能前两种；平台违规下架必填非空原因，其他动作禁止原因；成功 204 |
| `POST /mall4cloud_product/m/spu/relisting_application`；`product:spu:relisting:apply` | 补充商家专用路径，缺省/`MERCHANT`；`{spuId,contentRevision,applicationText}`，返回当前详情 200；`PLATFORM` 返回 401 |
| `PUT /mall4cloud_product/platform/spu/relisting_review`；`product:spu:relisting:review` | 补充平台专用路径，必须显式 `PLATFORM`；`{spuId,applicationNo,decision:"APPROVE"\|"REJECT",note?}`；拒绝必填说明，批准可选非空说明；成功 204 |

ID、版本及申请序号为规范十进制字符串，受有符号 64 位范围限制；请求中的版本和审核序号须为正数。原因、申请说明、审核说明最多 1000 字符，要求填写时不得为空白。写接口仅接受 JSON、无查询参数，正文上限 16 KiB，拒绝未知/重复字段、尾随 JSON、显式 null 及类型强制转换。直接读取原始正文，在媒体类型及正文解析之前鉴权；GET 不允许正文，表单/流式正文也不能被误当查询参数。所有响应 `Cache-Control: no-store`。

详情包含 `spuId`、可空 `shopId`、`published`、`status`（`PUBLISHED/UNPUBLISHED/VIOLATION/PENDING_REVIEW`）、字符串 `contentRevision/applicationNo`、可空字符串 `submittedRevision`、布尔 `applicationStale`、`violationReason/applicationText/reviewDecision/reviewNote` 及可空 ISO 时间 `requestedAt/reviewedAt`。无申请时计数为 `"0"`；审核结果为 `APPROVED/REJECTED` 或 null。公开商品与购物车 DTO 不增加这些内部字段。

### 转换、内容版本与重试

普通上架需复核分类及祖先、所填品牌可用，以及现存属性快照与 SKU 一致性；违规或待审商品即使平台操作也不能直接普通上架（409）。普通下架仅令 `published=false`，不清除违规或审核元数据。相同普通目标状态无操作返回 204，不写重复审计。平台违规下架设置 `BLOCKED` 并保存原因、清除活动申请及旧审核结果，保留单调递增申请计数；已经违规下架且原因相同的重复请求不变更或再次审计，拒绝后的申请记录也保留。

每次成功完整编辑或快捷编辑将 `content_revision` 增加 1，即使提交相同值；保留上架状态及审核字段。待审期间可编辑，原申请保留但 `applicationStale=true`，平台不能批准或拒绝旧内容。申请须匹配当前内容版本、商品具备可上架条件，且处于违规下架或申请已过期的待审状态。被拒绝后，必须先成功保存一个新内容版本才能再次申请；不判断修改是否构成实质纠正。提交时申请计数加 1、记录当前内容版本及说明并进入 `PENDING`，保持下架。同版本同说明的待审重试返回原详情且不审计；同版本不同说明冲突 409。

审批须匹配当前申请序号且申请版本仍等于当前内容版本。批准再次复核可上架条件后，清除违规原因、设置 `CLEAR` 并立即上架；不会自动启用分类或品牌。拒绝保持 `BLOCKED` 与下架，保留原违规原因和申请信息，另存拒绝意见。同一已决定申请、相同决定及说明可重试 204，不重复审计，也不改变其后普通下架或编辑的结果。新违规会清除旧决定，新申请递增序号，旧审批均不能覆盖它们。无需 `Idempotency-Key`。

所有变更使用 `READ_COMMITTED`，固定全局目录锁→实际店铺锁并在等待后重读；状态、版本与 `SPU_STATUS_CHANGE/SPU_RELIST_APPLY/SPU_RELIST_REVIEW` 审计原子提交，失败回滚。平台审计保留真实员工及目标店铺。平台可读取、普通下架或违规下架无归属旧商品；商家对无归属/跨店商品返回 404。上架、申请、批准必须有明确归属及完整可验证的录入元数据，否则 409，不补造旧归属或属性快照。格式错误或未知身份选择头 400，错误身份域/无效会话 401，无权限或商家违规下架 403，不存在/跨店 404，转换/过期版本/目录冲突 409，授权、数据库及事务故障 503。

### 迁移与既有边界

Flyway V13 仅扩展 `product_spu`：正数 `content_revision` 默认 1，`moderation_state` 为 `CLEAR/BLOCKED/PENDING` 默认 `CLEAR`，以及原因、申请计数/版本/说明、决定/意见和时间；数据库约束违规与待审必须下架，待审需有效申请元数据。旧下架数据仍为 `CLEAR+published=false`，不推测为违规。保留 `published` 为公开详情与购物车可见性开关，违规/待审均不可在售；购物车保留快照，失效原因仍为 `UNPUBLISHED`，选中报价 409。分类级联下架仅改变 `published`，保留违规原因、待审版本及审核信息，恢复分类不自动恢复商品。

无新数据库、Leaf 标签或发号调用，不定义 SPU 聚合最低价格，不实现搜索列表、订单或前端。授权及 V13 部署见[部署说明](../../../deploy/README.md#商品上下架与违规审核)，验证见[测试说明](../../../tests/README.md#商品上下架与违规审核验证)。

## 会员购物车基础与 SKU 原价报价（product-db）

依据[需求 §3.3.6–9](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=26)、[设计 §3.3.6–9](../../../docs/网上商城系统--概要设计说明书.pdf#page=38)及用户接口表 #30–37（设计第 88 页）。本增量提供持久化、增改数量、选中、删除、统计、失效项及按当前 SKU 原价报价；不代表订单创建或完整优惠结算完成。HTTP 方法、DTO、错误码、配送合并规则、幂等、统计口径、选中状态、快照及金额表示属于补充实现契约，原文接口表及摘录保留在后。

### 身份、路径与请求

所有路径位于 `/mall4cloud_product/a/shop_cart`，要求真实会员 `Authorization: Bearer <token>`。每次请求（含幂等重放）均调用 user 既有本人资料接口，实时验证会员会话及账号启用状态；会员 ID 仅取验证结果，不接受请求指定会员、店铺、单价或金额，商家/平台令牌不能代替会员身份。product 不直连 user 数据库，服务故障或畸形身份结果返回 503，无效或失效身份 401。

| 方法与后缀 | 请求及结果 |
|---|---|
| `GET /info` | 无查询参数；按 `shops:[{shopId,items}]` 分组返回本人购物车，旧数据店铺未知时 `shopId:null`，不伪造店名 |
| `GET /amount_info` | 无查询参数；报价所有已选中项，成功返回 `{items,selectedCount,originalAmountFen,pricingBasis:"ORIGINAL_PRICE"}` |
| `POST /change_item` | ADD：`{action:"ADD",spuId,skuId,quantity,deliveryMethod}`；SET：`{action:"SET",cartItemId,quantity,deliveryMethod}`；返回 `{cartItemId,quantity}` |
| `POST /chek_items` | `{selected,cartItemIds:[...]}` 或 `{selected,all:true}`，二者互斥，持久化勾选状态后返回当前已选项严格报价；失效返回 409 并回滚本次勾选，保留原文 `chek_items` 拼写 |
| `DELETE /delete_item` | 正文 `{cartItemIds:[...]}`，非空、无重复，支持单项或批量删除 |
| `DELETE /delete_all` | 无正文，只清空本人购物车 |
| `GET /prod_count` | 无查询参数；返回 `{count,validCount}`，均为字符串数量总和，不是行数 |
| `GET /expiry_prod_list` | 无查询参数；返回 `{items:[...]}`，含本人当前失效项及原因，不自动删除 |

所有 ID 为正整数字符串；`quantity` 必须为正 32 位整数；0 不隐式删除，删除确认后的操作走显式删除接口。ADD 按会员+SKU 合并（相同 SPU/规格对应稳定 SKU ID），用合并后数量重新校验实时库存；SET 是已有项的绝对数量，不能用其他会员的项。配送方式 `deliveryMethod` 必须显式为 `EXPRESS`（快递）、`LOCAL`（同城）或 `PICKUP`（自提），不设默认；同 SKU 即使配送不同仍合并，采用本次显式配送，保留该项既有选中状态。新项默认选中 true，选中状态持久化。批量操作先校验全体所有权，不存在或跨会员项返回 404，整批回滚。

仅 ADD 要求 `Idempotency-Key`，格式 `[A-Za-z0-9._:-]{1,128}`。同一会员/key 保存规范化请求及首次 `{cartItemId,quantity}`；同请求重放只返回首次结果，不再次累加或更改配送，即使商品或购物项之后被删除。相同 key 用于不同请求返回 409；每次新意图使用新 key，响应丢失重试复用原 key。重放仍检查当前会员身份。该幂等规则是避免网络重试重复加购的补充契约。

所有购物车接口拒绝查询参数；正文拒绝未知字段、重复 JSON 键、尾随 JSON 和隐式类型转换。枚举/格式/重复 ID 或缺 ADD 幂等键返回 400；不可加购商品、库存不足、幂等冲突及报价失效返回 409；本人项不存在或归属不符返回 404，数据库故障 503。两个 DELETE 成功返回 200 空正文。

### 实时有效性、展示与报价

购物项保留展示快照，不设指向 SPU/SKU 的外键阻挡商家删除；读取和报价实时校验商品存在、SKU 存在且属于该 SPU、上架状态、库存及价格。`info` 返回 `shops` 及字符串 `count`/`validCount`/`selectedCount`。每项包含 `cartItemId`、`spuId`、`skuId`、可空 `shopId`、`name`/`mainImage`/`specs`（属性名→值）、数量、配送、选中状态、`valid`、`invalidReason`、字符串或 null 的 `unitPriceFen`/`subtotalFen`、整数或 null 的 `availableStock`；商品和 SKU 均存在且正确关联时，名称、主图、店铺和规格取实时值；否则回退展示快照。单价和库存仅在 SKU 归属匹配时返回，`SKU_MISMATCH` 不展示其他商品的价格或库存。失效项可展示仍能可信读取的单价，但 `subtotalFen` 为 null；快照不是价格或库存依据。`count` 包含失效项数量，`validCount` 为有效项数量总和，`selectedCount` 为已选项数量总和。

失效原因包括 `PRODUCT_MISSING`、`SKU_MISSING`、`SKU_MISMATCH`、`UNPUBLISHED`、`INSUFFICIENT_STOCK`、`PRICE_UNAVAILABLE`。旧商品缺少 `price_fen` 时，允许从既有元价格精确转换为正整数分；不能整分转换或非正价格视为不可报价，禁止舍入或假造零价。

金额按实时 SKU 单价×数量以整数分精确计算，金额及数量汇总以字符串输出，避免 JavaScript 大整数精度损失；不依赖 SPU 聚合最低价格命名。`amount_info` 任一已选项失效即返回 409，不静默跳过；无选中项返回数量和原价金额 0。`chek_items` 按原文“计算价格”执行报价，并补充持久化选中状态；任一当前已选项失效则 409，勾选变更同事务回滚。`amount_info` 可单独读取当前已选项报价。报价不预占或扣减库存，不创建订单，不返回假定优惠、积分、运费或支付金额；订单提交时仍须重新验证实时库存与价格。

### 持久化、部署与验证范围

所有购物车响应使用 `Cache-Control: no-store`。购物车事务使用 `READ_COMMITTED`；读取商品状态时依次获取会员锁→全局目录锁→按店铺 ID 升序的店铺锁，避免锁前查询建立旧快照；该并发策略属于补充实现契约。

Flyway V12 在 product 库增加 `product_member_cart_lock`、`product_member_cart_item`、`product_member_cart_request` 三张表，会员内变更串行执行；购物项采用内部自增 ID 并以字符串返回，不为其增加 Leaf 标签，不改既有业务 Leaf 初始化。商品删除不清除快照或 ADD 首次响应历史。购物车展示与统计批量关联当前商品数据，统计不解码规格；批量选择/删除先分批校验全部归属，再以每批最多 500 项更新或删除，任一失败整批回滚。product 通过 `USER_URL` 指向 user（直启默认 `http://localhost:9105`，Compose 为 `http://user:9105`），user 仍需连通 auth、数据库并配置既有登录服务密钥。没有新增默认会员或购物车数据。

使用既有商品测试命令验证，范围见[测试说明](../../../tests/README.md#会员购物车验证)。前端登录跳转/删除确认、配送业务履约、促销折扣、优惠券、运费、积分、发票、地址、订单和支付仍待后续；本段不声明完整 §3.3.9 结算已完成。

## SKU 库存锁定（product-db）

对应[需求 §3.3.9–11、§3.3.13](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=28)和[设计 §4.1.1 第 88–89 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)的 #38–42。五项操作共用 `/mall4cloud_product/a/sku_stock_lock`。HTTP 方法、字段、权限、状态和重试规则是项目补充约定。

| 编号 | 方法 | 调用方及行为 |
|---|---|---|
| #38 | GET | 会员查询本人记录数组，按创建时间、订单号倒序。可传 `page=1&size=20`，每页 1–100 条 |
| #39 | GET | 会员传 `?orderNo=ORD1001` 查询本人单条记录，不可混用分页参数。不存在或不属于本人返回 404 |
| #40 | POST | 订单服务按下方 JSON 整单预占。成功返回 200 及记录 |
| #41 | PUT | 订单服务确认支付，正文为 `{"orderNo":"ORD1001","status":"CONFIRMED"}`，成功返回 204 |
| #42 | DELETE | 订单取消或支付失败时，订单服务传 `?orderNo=ORD1001`，不带正文。解除预占，保留历史防止重复入账，成功返回 204 |

示例预占请求使用虚构的订单、会员和商品编号。调用时替换成真实数据。

```json
{"orderNo":"ORD1001","memberId":"51","items":[{"spuId":"101","skuId":"203","quantity":3}]}
```

会员凭 `Authorization: Bearer <token>` 读取，身份由 user 实时校验。写入只接受订单服务直连 product 时携带的专用 `X-Order-Service-Token`。网关移除此头。订单服务须从已核验的订单获取会员及商品，不允许客户端指示已支付。配置见[部署说明](../../../deploy/README.md#sku-库存锁定)。

订单号全局唯一，1–64 位 ASCII 字母、数字、下划线或连字符，首位为字母或数字。会员、商品和 SKU ID 使用规范正整数字符串。每单 1–100 个不同 SKU，数量为正 32 位整数。POST、PUT 只接收不超过 16 KiB 的 JSON，不带查询参数。记录返回请求中的三项及 `status`、`createdAt`、`expiresAt`、`updatedAt`。同订单号、同会员、同一组明细重试会返回当前记录，明细顺序无关，不延长截止时间，也不重开已结束的预占。订单服务应检查状态与截止时间。

预占成功进入 `LOCKED`，从可售量转入锁定量。详情和购物车只读可售量，商家录入与编辑按两者之和维护实物库存。有预占的 SKU 不可删除。支付成功转为 `CONFIRMED`，扣掉锁定量和商品总库存，不再扣可售量。取消转为 `RELEASED`，超时转为 `EXPIRED`，均只归还一次可售量。已确认订单的退款退库需要另行处理。购物车报价不预占。

30 分钟支付窗口从首次预占开始，以数据库时间为准。后台每 30 秒处理最多 100 个过期订单。扫描前也拒绝过期确认。重复确认已确认订单、重复释放已释放或已过期订单均返回 204。参数错误 400，会员会话无效 401，写入凭据不符 403，记录不存在 404，库存不足、商品下架、规格归属不符、订单号复用冲突或状态冲突 409，写入密钥未配置或依赖故障 503。任一明细失败，整单事务回滚。

商品服务只管理库存。订单创建、支付结果核验、订单超时关闭和跨服务失败补偿由后续订单与支付服务对接。参见[库存验证](../../../tests/README.md#sku-库存锁定验证)。

## 接口原文对照

以下为两份文档的设计记录，不代表已经实现。按调用端和原表序号保留重复路径；地址仅合并排版空白，保留原文端口、拼写和重复斜杠。两表都未逐项声明 HTTP 方法。相关业务章节是场景对照，不替代接口契约。

### 用户端

#### 用户端 #24 · 获取属性信息

**设计原文**（§4.1.1，[PDF 第 87 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=87)）：`http://localhost:9114/mall4cloud_product/ua/attr` ｜ 获取属性信息

**需求原文**（接口表 #24，[PDF 第 113 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113)）：`http://localhost:9114/mall4cloud_product/ua/attr` ｜ 获取属性信息

相关场景原文：[需求 §3.3.4 商品浏览-商品详情查看](#r-3-3-4)；[设计 §3.3.4 商品浏览-详情界面定义](#d-3-3-4)。

#### 用户端 #25 · 获取品牌信息列表

**设计原文**（§4.1.1，[PDF 第 87 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=87)）：`http://localhost:9114/mall4cloud_product/ua/brand/page` ｜ 获取品牌信息列表

**需求原文**（接口表 #25，[PDF 第 113 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113)）：`http://localhost:9114/mall4cloud_product/ua/brand/page` ｜ 获取品牌信息列表

相关场景原文：[需求 §3.3.5 商品浏览-商品搜索与筛选](#r-3-3-5)；[设计 §3.3.5 商品浏览-商品搜索与筛选界面定义](#d-3-3-5)。

#### 用户端 #26 · 置顶品牌列表

**设计原文**（§4.1.1，[PDF 第 87 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=87)）：`http://localhost:9114/mall4cloud_product/ua/brand/top_brand_list` ｜ 置顶品牌列表

**需求原文**（接口表 #26，[PDF 第 113 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113)）：`http://localhost:9114/mall4cloud_product/ua/brand/top_brand_list` ｜ 置顶品牌列表

相关场景原文：[需求 §3.3.5 商品浏览-商品搜索与筛选](#r-3-3-5)；[设计 §3.3.5 商品浏览-商品搜索与筛选界面定义](#d-3-3-5)。

#### 用户端 #27 · 分类-推荐品牌信息列表

**设计原文**（§4.1.1，[PDF 第 87 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=87)）：`http://localhost:9114/mall4cloud_product/ua/brand/list_by_category` ｜ 分类-推荐品牌信息列表

**需求原文**（接口表 #27，[PDF 第 113 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113)）：`http://localhost:9114/mall4cloud_product/ua/brand/list_by_category` ｜ 分类-推荐品牌信息列表

相关场景原文：[需求 §3.3.5 商品浏览-商品搜索与筛选](#r-3-3-5)；[设计 §3.3.5 商品浏览-商品搜索与筛选界面定义](#d-3-3-5)。

#### 用户端 #28 · 获取置顶分类下的分类列表

**设计原文**（§4.1.1，[PDF 第 87 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=87)）：`http://localhost:9114/mall4cloud_product/ua/category/category_list` ｜ 获取置顶分类下的分类列表

**需求原文**（接口表 #28，[PDF 第 113 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113)）：`http://localhost:9114/mall4cloud_product/ua/category/category_list` ｜ 获取置顶分类下的分类列表

相关场景原文：[需求 §3.3.3 商品浏览-商品分类](#r-3-3-3)；[设计 §3.3.2 商品浏览-分类界面定义](#d-3-3-2)。

#### 用户端 #29 · 店铺/平台的全部分类列表

**设计原文**（§4.1.1，[PDF 第 87–88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=87)）：`http://localhost:9114/mall4cloud_product//ua/category/shop_category_list` ｜ 店铺/平台的全部分类列表

**需求原文**（接口表 #29，[PDF 第 113 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113)）：`http://localhost:9114/mall4cloud_product//ua/category/shop_category_list` ｜ 店铺/平台的全部分类列表

相关场景原文：[需求 §3.3.3 商品浏览-商品分类](#r-3-3-3)；[设计 §3.3.2 商品浏览-分类界面定义](#d-3-3-2)。

#### 用户端 #30 · 获取用户购物车信息

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/info` ｜ 获取用户购物车信息

**需求原文**（接口表 #30，[PDF 第 113–114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/info` ｜ 获取用户购物车信息

相关场景原文：[需求 §3.3.9 购物车管理-结算商品](#r-3-3-9)；[设计 §3.3.9 购物车管理-结算商品界面定义](#d-3-3-9)。

#### 用户端 #31 · 获取用户购物车金额信息

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/amount_info` ｜ 获取用户购物车金额信息

**需求原文**（接口表 #31，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/amount_info` ｜ 获取用户购物车金额信息

相关场景原文：[需求 §3.3.9 购物车管理-结算商品](#r-3-3-9)；[设计 §3.3.9 购物车管理-结算商品界面定义](#d-3-3-9)。

#### 用户端 #32 · 删除购物车物品

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/delete_item` ｜ 删除购物车物品

**需求原文**（接口表 #32，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/delete_item` ｜ 删除购物车物品

相关场景原文：[需求 §3.3.8 购物车管理-删除商品](#r-3-3-8)；[设计 §3.3.8 购物车管理-删除商品界面定义](#d-3-3-8)。

#### 用户端 #33 · 清空购物车

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/delete_all` ｜ 清空购物车

**需求原文**（接口表 #33，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/delete_all` ｜ 清空购物车

相关场景原文：[需求 §3.3.8 购物车管理-删除商品](#r-3-3-8)；[设计 §3.3.8 购物车管理-删除商品界面定义](#d-3-3-8)。

#### 用户端 #34 · 计算价格

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/chek_items` ｜ 计算价格

**需求原文**（接口表 #34，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/chek_items` ｜ 计算价格

相关场景原文：[需求 §3.3.9 购物车管理-结算商品](#r-3-3-9)；[设计 §3.3.9 购物车管理-结算商品界面定义](#d-3-3-9)。

#### 用户端 #35 · 添加、修改购物车物品

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/change_item` ｜ 添加、修改购物车物品

**需求原文**（接口表 #35，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/change_item` ｜ 添加、修改购物车物品

相关场景原文：[需求 §3.3.6 购物车管理-添加商品](#r-3-3-6)；[需求 §3.3.7 购物车管理-编辑商品数量](#r-3-3-7)；[设计 §3.3.6 购物车管理-添加商品界面定义](#d-3-3-6)；[设计 §3.3.7 购物车管理-编辑商品界面定义](#d-3-3-7)。

#### 用户端 #36 · 获取购物车商品数量

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/prod_count` ｜ 获取购物车商品数量

**需求原文**（接口表 #36，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/prod_count` ｜ 获取购物车商品数量

相关场景原文：[需求 §3.3.6 购物车管理-添加商品](#r-3-3-6)；[设计 §3.3.6 购物车管理-添加商品界面定义](#d-3-3-6)。

#### 用户端 #37 · 获取购物车失效商品信息

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/expiry_prod_list` ｜ 获取购物车失效商品信息

**需求原文**（接口表 #37，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/shop_cart/expiry_prod_list` ｜ 获取购物车失效商品信息

相关场景原文：[需求 §3.3.9 购物车管理-结算商品](#r-3-3-9)；[设计 §3.3.9 购物车管理-结算商品界面定义](#d-3-3-9)。

#### 用户端 #38 · 获取库存锁定信息列表

**设计原文**（§4.1.1，[PDF 第 88 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 获取库存锁定信息列表

**需求原文**（接口表 #38，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 获取库存锁定信息列表

相关场景原文：[需求 §3.3.10 订单管理-下单](#r-3-3-10)。

相关设计原文：[设计 §3.3.10 订单管理-创建订单界面定义](#d-3-3-10)。

#### 用户端 #39 · 获取库存锁定信息

**设计原文**（§4.1.1，[PDF 第 88–89 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=88)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 获取库存锁定信息

**需求原文**（接口表 #39，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 获取库存锁定信息

相关场景原文：[需求 §3.3.10 订单管理-下单](#r-3-3-10)。

相关设计原文：[设计 §3.3.10 订单管理-创建订单界面定义](#d-3-3-10)。

#### 用户端 #40 · 保存库存锁定信息

**设计原文**（§4.1.1，[PDF 第 89 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=89)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 保存库存锁定信息

**需求原文**（接口表 #40，[PDF 第 114 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 保存库存锁定信息

相关场景原文：[需求 §3.3.10 订单管理-下单](#r-3-3-10)。

相关设计原文：[设计 §3.3.10 订单管理-创建订单界面定义](#d-3-3-10)。

#### 用户端 #41 · 更新库存锁定信息

**设计原文**（§4.1.1，[PDF 第 89 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=89)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 更新库存锁定信息

**需求原文**（接口表 #41，[PDF 第 114–115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 更新库存锁定信息

相关场景原文：[需求 §3.3.10 订单管理-下单](#r-3-3-10)。

相关设计原文：[设计 §3.3.10 订单管理-创建订单界面定义](#d-3-3-10)。

#### 用户端 #42 · 删除库存锁定信息

**设计原文**（§4.1.1，[PDF 第 89 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=89)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 删除库存锁定信息

**需求原文**（接口表 #42，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9114/mall4cloud_product/a/sku_stock_lock` ｜ 删除库存锁定信息

相关场景原文：[需求 §3.3.10 订单管理-下单](#r-3-3-10)。

相关设计原文：[设计 §3.3.10 订单管理-创建订单界面定义](#d-3-3-10)。

#### 用户端 #43 · 获取商品详情信息

**设计原文**（§4.1.1，[PDF 第 89 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=89)）：`http://localhost:9114/mall4cloud_product/ua/spu/prod_info` ｜ 获取商品详情信息

**需求原文**（接口表 #43，[PDF 第 115 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115)）：`http://localhost:9114/mall4cloud_product/ua/spu/prod_info` ｜ 获取商品详情信息

相关场景原文：[需求 §3.3.4 商品浏览-商品详情查看](#r-3-3-4)；[设计 §3.3.4 商品浏览-详情界面定义](#d-3-3-4)。

### 商户端

#### 商户端 #27 · 获取属性信息列表

**设计原文**（§4.2.1，[PDF 第 93 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=93)）：`http://localhost:9114/mall4cloud_product/admin/attr/page` ｜ 获取属性信息列表

**需求原文**（接口表 #27，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/attr/page` ｜ 获取属性信息列表

相关场景原文：[需求 §3.4.3 商品管理-属性管理](#r-3-4-3)；[设计 §3.4.4 商品管理-属性管理界面定义](#d-3-4-4)。

#### 商户端 #28 · 获取属性信息

**设计原文**（§4.2.1，[PDF 第 93 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=93)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 获取属性信息

**需求原文**（接口表 #28，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 获取属性信息

相关场景原文：[需求 §3.4.3 商品管理-属性管理](#r-3-4-3)；[设计 §3.4.4 商品管理-属性管理界面定义](#d-3-4-4)。

#### 商户端 #29 · 保存属性信息

**设计原文**（§4.2.1，[PDF 第 93 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=93)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 保存属性信息

**需求原文**（接口表 #29，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 保存属性信息

相关场景原文：[需求 §3.4.3 商品管理-属性管理](#r-3-4-3)；[设计 §3.4.4 商品管理-属性管理界面定义](#d-3-4-4)。

#### 商户端 #30 · 更新属性信息

**设计原文**（§4.2.1，[PDF 第 93 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=93)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 更新属性信息

**需求原文**（接口表 #30，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 更新属性信息

相关场景原文：[需求 §3.4.3 商品管理-属性管理](#r-3-4-3)；[设计 §3.4.4 商品管理-属性管理界面定义](#d-3-4-4)。

#### 商户端 #31 · 删除属性信息

**设计原文**（§4.2.1，[PDF 第 93 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=93)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 删除属性信息

**需求原文**（接口表 #31，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 删除属性信息

相关场景原文：[需求 §3.4.3 商品管理-属性管理](#r-3-4-3)；[设计 §3.4.4 商品管理-属性管理界面定义](#d-3-4-4)。

#### 商户端 #32 · 根据分类及属性类别获取属性列表

**设计原文**（§4.2.1，[PDF 第 93 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=93)）：`http://localhost:9114/mall4cloud_product/admin/attr/get_attrs_by_category_id` ｜ 根据分类及属性类别获取属性列表

**需求原文**（接口表 #32，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/attr/get_attrs_by_category_id` ｜ 根据分类及属性类别获取属性列表

相关场景原文：[需求 §3.4.3 商品管理-属性管理](#r-3-4-3)；[设计 §3.4.4 商品管理-属性管理界面定义](#d-3-4-4)。

#### 商户端 #33 · 获取店铺中的销售属性

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/attr/get_shop_attrs` ｜ 获取店铺中的销售属性

**需求原文**（接口表 #33，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/attr/get_shop_attrs` ｜ 获取店铺中的销售属性

相关场景原文：[需求 §3.4.3 商品管理-属性管理](#r-3-4-3)；[设计 §3.4.4 商品管理-属性管理界面定义](#d-3-4-4)。

#### 商户端 #34 · 根据分类，获取品牌列表

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` ｜ 根据分类，获取品牌列表

**需求原文**（接口表 #34，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` ｜ 根据分类，获取品牌列表

相关场景原文：[需求 §3.4.6 商品管理-发布商品](#r-3-4-6)；[设计 §3.4.7 商品管理-发布商品界面定义](#d-3-4-7)。

#### 商户端 #35 · 获取店铺所有分类信息

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/category/shop_categories` ｜ 获取店铺所有分类信息

**需求原文**（接口表 #35，[PDF 第 118 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/category/shop_categories` ｜ 获取店铺所有分类信息

相关场景原文：[需求 §3.4.4 商品管理-分类管理](#r-3-4-4)；[设计 §3.4.5 商品管理-分类管理界面定义](#d-3-4-5)。

#### 商户端 #36 · 获取平台所有分类信息

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/category/platform_categories` ｜ 获取平台所有分类信息

**需求原文**（接口表 #36，[PDF 第 118–119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118)）：`http://localhost:9114/mall4cloud_product/admin/category/platform_categories` ｜ 获取平台所有分类信息

相关场景原文：[需求 §3.4.4 商品管理-分类管理](#r-3-4-4)；[设计 §3.4.5 商品管理-分类管理界面定义](#d-3-4-5)。

#### 商户端 #37 · 根据上级ID，获取分类列表

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/category/get_list_by_parent_id` ｜ 根据上级ID，获取分类列表

**需求原文**（接口表 #37，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/category/get_list_by_parent_id` ｜ 根据上级ID，获取分类列表

相关场景原文：[需求 §3.4.4 商品管理-分类管理](#r-3-4-4)；[设计 §3.4.5 商品管理-分类管理界面定义](#d-3-4-5)。

#### 商户端 #38 · 分类的启用禁用

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/category/category_enable_or_disable` ｜ 分类的启用禁用

**需求原文**（接口表 #38，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/category/category_enable_or_disable` ｜ 分类的启用禁用

相关场景原文：[需求 §3.4.4 商品管理-分类管理](#r-3-4-4)；[设计 §3.4.5 商品管理-分类管理界面定义](#d-3-4-5)。

#### 商户端 #39 · 获取分类信息

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 获取分类信息

**需求原文**（接口表 #39，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 获取分类信息

相关场景原文：[需求 §3.4.4 商品管理-分类管理](#r-3-4-4)；[设计 §3.4.5 商品管理-分类管理界面定义](#d-3-4-5)。

#### 商户端 #40 · 保存分类信息

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 保存分类信息

**需求原文**（接口表 #40，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 保存分类信息

相关场景原文：[需求 §3.4.4 商品管理-分类管理](#r-3-4-4)；[设计 §3.4.5 商品管理-分类管理界面定义](#d-3-4-5)。

#### 商户端 #41 · 更新分类信息

**设计原文**（§4.2.1，[PDF 第 94 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=94)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 更新分类信息

**需求原文**（接口表 #41，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 更新分类信息

相关场景原文：[需求 §3.4.4 商品管理-分类管理](#r-3-4-4)；[设计 §3.4.5 商品管理-分类管理界面定义](#d-3-4-5)。

#### 商户端 #42 · 删除分类

**设计原文**（§4.2.1，[PDF 第 95 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=95)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 删除分类

**需求原文**（接口表 #42，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 删除分类

相关场景原文：[需求 §3.4.4 商品管理-分类管理](#r-3-4-4)；[设计 §3.4.5 商品管理-分类管理界面定义](#d-3-4-5)。

#### 商户端 #43 · 查询spu

**设计原文**（§4.2.1，[PDF 第 95 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=95)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 查询spu

**需求原文**（接口表 #43，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 查询spu

相关场景原文：[需求 §3.4.5 商品管理-商品列表](#r-3-4-5)；[设计 §3.4.6 商品管理-商品列表界面定义](#d-3-4-6)。

#### 商户端 #44 · 删除spu

**设计原文**（§4.2.1，[PDF 第 95 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=95)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 删除spu

**需求原文**（接口表 #44，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 删除spu

相关场景原文：[需求 §3.4.5 商品管理-商品列表](#r-3-4-5)；[设计 §3.4.6 商品管理-商品列表界面定义](#d-3-4-6)。

#### 商户端 #45 · 商品上下架

**设计原文**（§4.2.1，[PDF 第 95 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=95)）：`http://localhost:9114/mall4cloud_product/m/spu/prod_status` ｜ 商品上下架

**需求原文**（接口表 #45，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/m/spu/prod_status` ｜ 商品上下架

相关场景原文：[需求 §3.4.5 商品管理-商品列表](#r-3-4-5)；[设计 §3.4.6 商品管理-商品列表界面定义](#d-3-4-6)。

#### 商户端 #46 · 更新spu信息

**设计原文**（§4.2.1，[PDF 第 95 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=95)）：`http://localhost:9114/mall4cloud_product/m/spu/update_spu_data` ｜ 更新spu信息

**需求原文**（接口表 #46，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/m/spu/update_spu_data` ｜ 更新spu信息

相关场景原文：[需求 §3.4.5 商品管理-商品列表](#r-3-4-5)；[设计 §3.4.6 商品管理-商品列表界面定义](#d-3-4-6)。

#### 商户端 #47 · 保存spu

**设计原文**（§4.2.1，[PDF 第 95 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=95)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 保存spu

**需求原文**（接口表 #47，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 保存spu

相关场景原文：[需求 §3.4.6 商品管理-发布商品](#r-3-4-6)；[设计 §3.4.7 商品管理-发布商品界面定义](#d-3-4-7)。

#### 商户端 #48 · 更新spu

**设计原文**（§4.2.1，[PDF 第 95 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=95)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 更新spu

**需求原文**（接口表 #48，[PDF 第 119 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 更新spu

相关场景原文：[需求 §3.4.6 商品管理-发布商品](#r-3-4-6)；[设计 §3.4.7 商品管理-发布商品界面定义](#d-3-4-7)。

### 平台端

#### 平台端 #40 · 获取属性信息列表

**设计原文**（§4.2.2，[PDF 第 101 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=101)）：`http://localhost:9114/mall4cloud_product/admin/attr/page` ｜ 获取属性信息列表

**需求原文**（接口表 #40，[PDF 第 124 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124)）：`http://localhost:9114/mall4cloud_product/admin/attr/page` ｜ 获取属性信息列表

相关场景原文：[需求 §3.5.4 商品管理-属性管理](#r-3-5-4)；[设计 §3.5.5 商品管理-属性管理界面定义](#d-3-5-5)。

#### 平台端 #41 · 获取属性信息

**设计原文**（§4.2.2，[PDF 第 101 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=101)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 获取属性信息

**需求原文**（接口表 #41，[PDF 第 124 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 获取属性信息

相关场景原文：[需求 §3.5.4 商品管理-属性管理](#r-3-5-4)；[设计 §3.5.5 商品管理-属性管理界面定义](#d-3-5-5)。

#### 平台端 #42 · 保存属性信息

**设计原文**（§4.2.2，[PDF 第 101 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=101)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 保存属性信息

**需求原文**（接口表 #42，[PDF 第 124 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 保存属性信息

相关场景原文：[需求 §3.5.4 商品管理-属性管理](#r-3-5-4)；[设计 §3.5.5 商品管理-属性管理界面定义](#d-3-5-5)。

#### 平台端 #43 · 更新属性信息

**设计原文**（§4.2.2，[PDF 第 101 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=101)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 更新属性信息

**需求原文**（接口表 #43，[PDF 第 124 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 更新属性信息

相关场景原文：[需求 §3.5.4 商品管理-属性管理](#r-3-5-4)；[设计 §3.5.5 商品管理-属性管理界面定义](#d-3-5-5)。

#### 平台端 #44 · 删除属性信息

**设计原文**（§4.2.2，[PDF 第 101 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=101)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 删除属性信息

**需求原文**（接口表 #44，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/attr` ｜ 删除属性信息

相关场景原文：[需求 §3.5.4 商品管理-属性管理](#r-3-5-4)；[设计 §3.5.5 商品管理-属性管理界面定义](#d-3-5-5)。

#### 平台端 #45 · 根据分类及属性类别获取属性列表

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/attr/get_attrs_by_category_id` ｜ 根据分类及属性类别获取属性列表

**需求原文**（接口表 #45，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/attr/get_attrs_by_category_id` ｜ 根据分类及属性类别获取属性列表

相关场景原文：[需求 §3.5.4 商品管理-属性管理](#r-3-5-4)；[设计 §3.5.5 商品管理-属性管理界面定义](#d-3-5-5)。

#### 平台端 #46 · 获取店铺中的销售属性

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/attr/get_shop_attrs` ｜ 获取店铺中的销售属性

**需求原文**（接口表 #46，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/attr/get_shop_attrs` ｜ 获取店铺中的销售属性

相关场景原文：[需求 §3.5.4 商品管理-属性管理](#r-3-5-4)；[设计 §3.5.5 商品管理-属性管理界面定义](#d-3-5-5)。

#### 平台端 #47 · 根据分类，获取品牌列表

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` ｜ 根据分类，获取品牌列表

**需求原文**（接口表 #47，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` ｜ 根据分类，获取品牌列表

相关场景原文：[需求 §3.5.5 商品管理-品牌管理](#r-3-5-5)；[设计 §3.5.6 商品管理-品牌管理界面定义](#d-3-5-6)。

#### 平台端 #48 · 获取店铺所有分类信息

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/category/shop_categories` ｜ 获取店铺所有分类信息

**需求原文**（接口表 #48，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/category/shop_categories` ｜ 获取店铺所有分类信息

相关场景原文：[需求 §3.5.6 商品管理-分类管理](#r-3-5-6)；[设计 §3.5.7 商品管理-分类管理界面定义](#d-3-5-7)。

#### 平台端 #49 · 获取平台所有分类信息

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/category/platform_categories` ｜ 获取平台所有分类信息

**需求原文**（接口表 #49，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/category/platform_categories` ｜ 获取平台所有分类信息

相关场景原文：[需求 §3.5.6 商品管理-分类管理](#r-3-5-6)；[设计 §3.5.7 商品管理-分类管理界面定义](#d-3-5-7)。

#### 平台端 #50 · 根据上级ID，获取分类列表

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/category/get_list_by_parent_id` ｜ 根据上级ID，获取分类列表

**需求原文**（接口表 #50，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/category/get_list_by_parent_id` ｜ 根据上级ID，获取分类列表

相关场景原文：[需求 §3.5.6 商品管理-分类管理](#r-3-5-6)；[设计 §3.5.7 商品管理-分类管理界面定义](#d-3-5-7)。

#### 平台端 #51 · 分类的启用禁用

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/category/category_enable_or_disable` ｜ 分类的启用禁用

**需求原文**（接口表 #51，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/category/category_enable_or_disable` ｜ 分类的启用禁用

相关场景原文：[需求 §3.5.6 商品管理-分类管理](#r-3-5-6)；[设计 §3.5.7 商品管理-分类管理界面定义](#d-3-5-7)。

#### 平台端 #52 · 获取分类信息

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 获取分类信息

**需求原文**（接口表 #52，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 获取分类信息

相关场景原文：[需求 §3.5.6 商品管理-分类管理](#r-3-5-6)；[设计 §3.5.7 商品管理-分类管理界面定义](#d-3-5-7)。

#### 平台端 #53 · 保存分类信息

**设计原文**（§4.2.2，[PDF 第 102 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 保存分类信息

**需求原文**（接口表 #53，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 保存分类信息

相关场景原文：[需求 §3.5.6 商品管理-分类管理](#r-3-5-6)；[设计 §3.5.7 商品管理-分类管理界面定义](#d-3-5-7)。

#### 平台端 #54 · 更新分类信息

**设计原文**（§4.2.2，[PDF 第 102–103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=102)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 更新分类信息

**需求原文**（接口表 #54，[PDF 第 125 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 更新分类信息

相关场景原文：[需求 §3.5.6 商品管理-分类管理](#r-3-5-6)；[设计 §3.5.7 商品管理-分类管理界面定义](#d-3-5-7)。

#### 平台端 #55 · 删除分类

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 删除分类

**需求原文**（接口表 #55，[PDF 第 125–126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125)）：`http://localhost:9114/mall4cloud_product/admin/category` ｜ 删除分类

相关场景原文：[需求 §3.5.6 商品管理-分类管理](#r-3-5-6)；[设计 §3.5.7 商品管理-分类管理界面定义](#d-3-5-7)。

#### 平台端 #56 · 根据分类，获取品牌列表

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` ｜ 根据分类，获取品牌列表

**需求原文**（接口表 #56，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` ｜ 根据分类，获取品牌列表

相关场景原文：[需求 §3.5.5 商品管理-品牌管理](#r-3-5-5)；[设计 §3.5.6 商品管理-品牌管理界面定义](#d-3-5-6)。

#### 平台端 #57 · 获取库存锁定信息列表

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock/page` ｜ 获取库存锁定信息列表

**需求原文**（接口表 #57，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock/page` ｜ 获取库存锁定信息列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #58 · 获取库存锁定信息

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` ｜ 获取库存锁定信息

**需求原文**（接口表 #58，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` ｜ 获取库存锁定信息

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #59 · 新增库存锁定信息

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` ｜ 新增库存锁定信息

**需求原文**（接口表 #59，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` ｜ 新增库存锁定信息

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #60 · 更新库存锁定信息

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` ｜ 更新库存锁定信息

**需求原文**（接口表 #60，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` ｜ 更新库存锁定信息

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #61 · 删除库存锁定信息

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` ｜ 删除库存锁定信息

**需求原文**（接口表 #61，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` ｜ 删除库存锁定信息

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #62 · 查询spu

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 查询spu

**需求原文**（接口表 #62，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 查询spu

相关场景原文：[需求 §3.5.7 商品管理-商品列表](#r-3-5-7)；[设计 §3.5.8 商品管理-列表管理界面定义](#d-3-5-8)。

#### 平台端 #63 · 删除spu

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 删除spu

**需求原文**（接口表 #63，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/admin/spu` ｜ 删除spu

相关场景原文：[需求 §3.5.7 商品管理-商品列表](#r-3-5-7)；[设计 §3.5.8 商品管理-列表管理界面定义](#d-3-5-8)。

#### 平台端 #64 · 商品上下架

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/m/spu/prod_status` ｜ 商品上下架

**需求原文**（接口表 #64，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/m/spu/prod_status` ｜ 商品上下架

相关场景原文：[需求 §3.5.7 商品管理-商品列表](#r-3-5-7)；[设计 §3.5.8 商品管理-列表管理界面定义](#d-3-5-8)。

#### 平台端 #65 · 更新spu信息

**设计原文**（§4.2.2，[PDF 第 103 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=103)）：`http://localhost:9114/mall4cloud_product/m/spu/update_spu_data` ｜ 更新spu信息

**需求原文**（接口表 #65，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/m/spu/update_spu_data` ｜ 更新spu信息

相关场景原文：[需求 §3.5.7 商品管理-商品列表](#r-3-5-7)；[设计 §3.5.8 商品管理-列表管理界面定义](#d-3-5-8)。

#### 平台端 #66 · 获取品牌信息列表

**设计原文**（§4.2.2，[PDF 第 104 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=104)）：`http://localhost:9114/mall4cloud_product/platform/brand/page` ｜ 获取品牌信息列表

**需求原文**（接口表 #66，[PDF 第 126 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/platform/brand/page` ｜ 获取品牌信息列表

相关场景原文：[需求 §3.5.5 商品管理-品牌管理](#r-3-5-5)；[设计 §3.5.6 商品管理-品牌管理界面定义](#d-3-5-6)。

#### 平台端 #67 · 新增品牌信息

**设计原文**（§4.2.2，[PDF 第 104 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=104)）：`http://localhost:9114/mall4cloud_product/platform/brand` ｜ 新增品牌信息

**需求原文**（接口表 #67，[PDF 第 126–127 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126)）：`http://localhost:9114/mall4cloud_product/platform/brand` ｜ 新增品牌信息

相关场景原文：[需求 §3.5.5 商品管理-品牌管理](#r-3-5-5)；[设计 §3.5.6 商品管理-品牌管理界面定义](#d-3-5-6)。

#### 平台端 #68 · 更新品牌信息

**设计原文**（§4.2.2，[PDF 第 104 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=104)）：`http://localhost:9114/mall4cloud_product/platform/brand` ｜ 更新品牌信息

**需求原文**（接口表 #68，[PDF 第 127 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127)）：`http://localhost:9114/mall4cloud_product/platform/brand` ｜ 更新品牌信息

相关场景原文：[需求 §3.5.5 商品管理-品牌管理](#r-3-5-5)；[设计 §3.5.6 商品管理-品牌管理界面定义](#d-3-5-6)。

#### 平台端 #69 · 删除品牌信息

**设计原文**（§4.2.2，[PDF 第 104 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=104)）：`http://localhost:9114/mall4cloud_product/platform/brand` ｜ 删除品牌信息

**需求原文**（接口表 #69，[PDF 第 127 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127)）：`http://localhost:9114/mall4cloud_product/platform/brand` ｜ 删除品牌信息

相关场景原文：[需求 §3.5.5 商品管理-品牌管理](#r-3-5-5)；[设计 §3.5.6 商品管理-品牌管理界面定义](#d-3-5-6)。

#### 平台端 #70 · 获取品牌信息

**设计原文**（§4.2.2，[PDF 第 104 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=104)）：`http://localhost:9114/mall4cloud_product/platform/brand` ｜ 获取品牌信息

**需求原文**（接口表 #70，[PDF 第 127 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127)）：`http://localhost:9114/mall4cloud_product/platform/brand` ｜ 获取品牌信息

相关场景原文：[需求 §3.5.5 商品管理-品牌管理](#r-3-5-5)；[设计 §3.5.6 商品管理-品牌管理界面定义](#d-3-5-6)。

#### 平台端 #71 · 更新品牌信息状态（启用或禁用）

**设计原文**（§4.2.2，[PDF 第 104 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=104)）：`http://localhost:9114/mall4cloud_product/platform/brand/update_brand_status` ｜ 更新品牌信息状态（启用或禁用）

**需求原文**（接口表 #71，[PDF 第 127 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127)）：`http://localhost:9114/mall4cloud_product/platform/brand/update_brand_status` ｜ 更新品牌信息状态（启用或禁用）

相关场景原文：[需求 §3.5.5 商品管理-品牌管理](#r-3-5-5)；[设计 §3.5.6 商品管理-品牌管理界面定义](#d-3-5-6)。

### 需求正文原文（同一章节仅收录一次）

<a id="r-3-3-3"></a>

#### §3.3.3 商品浏览-商品分类

[查看原 PDF（第 22 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=22)

> ##### 3.3.3.1 描述和优先级
>
> - 描述：用于展示平台的三级分类体系。页面左侧展示一级分类列表，右侧根据选中的一级分类动态展示对应的二级分类及下属三级分类，支持用户通过分类导航快速查找商品，同时提供搜索入口跳转至搜索页面，以及基于三级分类跳转至对应商品列表页的功能。
> - 优先级：高
>
> ##### 3.3.3.2 输入
>
> - 一级分类：用户点击左侧一级分类列表中的某一项，输入该分类的索引，用于切换右侧展示的二级分类内容；
> - 二级分类选择：用户点击右侧二级分类项，输入该分类的 ID和名称，用于定位目标分类并跳转至商品列表页；
> - 搜索入口：用户点击顶部搜索框，触发跳转至搜索页面的操作。
>
> ##### 3.3.3.3 操作
>
> - 加载分类数据：页面加载时，系统自动调用接口获取平台的一、二、三级分类数据（包含分类名称、图标 URL、子分类列表等），并初始化页面展示；
> - 切换一级分类：用户点击左侧一级分类列表中的某一项，系统更新选中索引，并将右侧二级分类列表切换为当前一级分类下的二级分类数据；
> - 跳转至搜索页面：用户点击顶部搜索框，系统触发页面跳转，导航至搜索页面；
> - 跳转至商品列表页：用户点击右侧二级分类项，系统携带该分类的 ID和名称，跳转至商品列表页，用于展示该分类下的商品；
> - 获取购物车数量：页面显示时，系统自动调用工具函数获取购物车商品数量，用于在页面中展示（如购物车图标右上角的数字提示）。
>
> ##### 3.3.3.4 输出
>
> 分类数据展示：系统展示从接口获取的三级分类结构，具体包括：左侧一级分类列表：显示所有一级分类的名称，当前选中项通过高亮样式区分；右侧二级分类及三级分类：根据选中的一级分类，展示对应的二级分类名称，以及每个二级分类下的三级分类；一级分类广告图：右侧顶部显示当前选中一级分类的广告图。

<a id="r-3-3-4"></a>

#### §3.3.4 商品浏览-商品详情查看

[查看原 PDF（第 23 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=23)

> ##### 3.3.4.1 描述和优先级
>
> - 描述：商品查看功能允许已登录或未登录的用户浏览商城中的商品详情，包括商品基本信息（名称、价格、库存等）、图片展示、规格参数、用户评价等内容。用户可通过搜索、分类导航或商品列表进入商品详情页，并可执行加入购物车、收藏商品、分享商品、立即购买等操作。
> - 优先级：高
>
> ##### 3.3.4.1 输入
>
> - 商品 ID：通过 URL 参数传递的商品唯一标识符
> - 搜索关键词：用户在搜索框中输入的关键词
> - 分类筛选：用户选择的商品分类
> - 排序方式：用户选择的排序条件
> - 筛选条件：用户选择的筛选参数（如价格区间、品牌、颜色等）
> - 分页：用户浏览的页码和每页显示数量
>
> ##### 3.3.4.3 操作
>
> - 根据商品 ID 查询商品主信息（名称、价格、库存、描述等）。
> - 查询商品图片列表（主图、详情图、缩略图）。
> - 查询商品规格参数（如尺寸、颜色、材质等）。
> - 查询商品关联的促销活动（限时折扣、满减等）。
> - 查询用户评价（分页展示，默认最新评价在前）。
> - 查询用户收藏状态（若用户已登录）。
> - 计算商品最终价格（考虑促销活动、会员折扣等）。
>
> ##### 3.3.4.4 输出
>
> - 商品详情页 HTML:完整的商品详情页面内容

<a id="r-3-3-5"></a>

#### §3.3.5 商品浏览-商品搜索与筛选

[查看原 PDF（第 24 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=24)

> ##### 3.3.5.1 描述和优先级
>
> - 描述：商品搜索与筛选功能允许用户通过关键词搜索或筛选条件（如分类、价格区间、品牌、上市时间、产地等）快速定位所需商品。系统将根据用户输入的条件动态过滤商品列表，并支持排序、分页等操作，提升用户查找商品的效率。
> - 优先级：高
>
> ##### 3.3.5.2 输入
>
> - 搜索关键字：用户在搜索框中输入的文本内容
> - 服务/折扣：用户选择的服务及促销
> - 品牌：用户选择的商品品牌
> - 类别：用户选择的商品类别
> - 运动户外项目；用户选择的运动户外项目类型
> - 上市时间：用户选择的上市时间
> - 产地：用户选择的商品产地
> - 排序方式：用户选择的排序方式
>
> ##### 3.3.5.3 操作
>
> - 对搜索关键词进行分词处理，提取关键信息。
> - 合并用户选择的筛选条件（分类、价格、品牌等）。
> - 构建数据库查询条件（SQL 或搜索引擎查询语句）。
> - 根据处理后的搜索条件查询商品列表。
> - 支持多索引联合查询（如商品名称、描述、标签）。
> - 按照用户选择的排序规则对商品列表进行排序。
>
> ##### 3.3.5.4 输出
>
> - 搜索结果页 HTML：完整的搜索结果页面内容，包含商品列表、筛选面板、分页控件等

<a id="r-3-3-6"></a>

#### §3.3.6 购物车管理-添加商品

[查看原 PDF（第 25 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=25)

> ##### 3.3.6.1 描述和优先级
>
> - 描述：添加商品到购物车功能允许已登录用户将商品加入购物车，若用户未登录，添加商品至购物车时跳转至登录页面，登录后将商品添加至购物车，并支持选择商品规格、数量等参数。系统会根据用户选择计算商品总价，并实时更新购物车数量。用户的购物车数据会持久化存储。
> - 优先级：高
>
> ##### 3.3.6.2 输入
>
> - 商品 ID：用户要添加到购物车的商品唯一标识符
> - 商品规格选项：用户选择的商品规格（如颜色、尺寸、型号）
> - 购买数量：用户希望购买的商品数量
>
> ##### 3.3.6.3 操作
>
> - 查询商品实时库存，检查可用库存是否满足用户请求数量，若库存不足，返回错误提示"库存不足"
> - 查询用户购物车中是否已存在该商品（相同商品 ID 和规格），若存在，累加商品数量，需校验合并后总数量是否超过库存；若不存在，添加新商品记录到购物车。
> - 获取商品当前价格（考虑促销活动、会员折扣等），计算商品小计（单价 ×数量），若购物车中有多个商品，重新计算购物车总价和优惠金额。
>
> ##### 3.3.6.4 输出
>
> - 操作结果提示：加入购物车成功
> - 购物车数量更新：实时更新页面上的购物车商品总数

<a id="r-3-3-7"></a>

#### §3.3.7 购物车管理-编辑商品数量

[查看原 PDF（第 26 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=26)

> ##### 3.3.7.1 描述和优先级
>
> - 描述：用户可在购物车页面编辑商品数量，点击加号增加数量，点击减号减少数量，也可直接输入商品数量；若点击商品数量小于 1 时，弹出提示“要从购物车移除此商品吗？”点击取消返回购物车页面，点击确定则该商品从购物车中移除。
> - 优先级：高
>
> ##### 3.3.7.2 输入
>
> - 购物车项 ID：用户要编辑的购物车项唯一标识
> - 修改的商品购买数量
>
> ##### 3.3.7.3 操作
>
> - 检查数量是否为正整数
> - 若为减少商品数量，校验减少后数量不小于 1，否则弹出提示
> - 若为增加商品数量，校验增加后数量不大于商品库存，否则弹出提示
> - 更新数据库中用户购物车的商品数量
> - 重新计算商品小计价格（单价*新数量）
> - 若购物车中有多个商品，重新计算购物车总价和优惠金额
>
> ##### 3.3.7.4 输出
>
> - 购物车数据更新：实时更新页面上的购物车商品数量、小计和总价

<a id="r-3-3-8"></a>

#### §3.3.8 购物车管理-删除商品

[查看原 PDF（第 27 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=27)

> ##### 3.3.8.1 描述和优先级
>
> - 描述：购物车删除商品功能允许用户移除购物车中的特定商品项。系统支持单条删除和批量删除操作，并在删除后实时更新购物车总价和商品数量统计。删除操作不可逆，已删除商品需重新添加才能再次购买。
> - 优先级：高
>
> ##### 3.3.8.2 输入
>
> - 购物车项 ID：用户要删除的购物车项唯一标识符（单条删除）
> - 购物车项 ID 列表：用户要删除的多个购物车项 ID（批量删除）
>
> ##### 3.3.8.3 操作
>
> - 检验当前用户权限是否可以删除购物车
> - 从数据库中删除对应的购物车项纪录
> - 若为批量删除，遍历 ID 列表删除所有购物车项
> - 重新计算购物车总价和商品数量统计
>
> ##### 3.3.8.4 输出
>
> - 操作结果提示：用户删除成功时提示“删除成功”
> - 购物车数据更新：实时更新页面上的购物车商品数量和总价

<a id="r-3-3-9"></a>

#### §3.3.9 购物车管理-结算商品

[查看原 PDF（第 28 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=28)

> ##### 3.3.9.1 描述和优先级
>
> - 描述：结算商品功能是连接购物车与订单系统的核心环节，负责将用户选择的商品转化为可支付的订单。该功能需处理复杂的业务逻辑，包括收货地址确认、支付方式选择、优惠券应用、订单备注、开具发票选择、积分抵扣及价格计算等操作。系统需校验商品库存状态、促销活动有效性，并生成可支付的订单记录。结算完成后，用户可进入支付流程完成订单。
> - 优先级：高
>
> ##### 3.3.9.2 输入
>
> - 购物车项 ID 列表：购物车项 ID 列表
> - 收货地址 ID：用户选择的收货地址 ID（若使用已有地址）
> - 新增收获地址：用户手动填写的收货地址（若新增地址）
> - 店铺优惠券 ID：用户选择的店铺优惠券 ID
> - 订单备注：用户填写的订单备注
> - 本次不开具发票：本次不开具发票标识
> - 开具发票：用户选择的发票类型和填写的发票信息
> - 平台优惠券 ID：用户选择的平台优惠券 ID
> - 积分抵扣：用户是否使用积分抵扣标识及积分抵扣信息
> - 商品总价：使用完优惠券及积分抵后后计算的商品总价
> - 应付运费：运费总额
>
> ##### 3.3.9.3 操作
>
> - 前置条件
>   - 验证用户登录状态，未登录则跳转登录页。
>   - 校验购物车项 ID 有效性，检查商品是否存在且可结算（未下架、库存充足）。
>   - 验证收货地址信息完整性（若新增地址，需校验格式）。
>   - 查询商品实时库存和价格，校验库存是否满足购买需求。
>   - 验证优惠券有效性（未过期、符合使用条件）。
> - 核心操作
>   - 遍历所有待结算商品，检查可用库存是否满足购买数量。
>   - 若任一商品库存不足，终止结算并返回错误提示。
>   - 获取商品当前价格（考虑促销活动、会员折扣等）。
>   - 计算商品小计（单价 × 数量）。
>   - 应用优惠券，计算优惠金额。
>   - 计算运费（根据商品重量、体积、收货地址等）。
>   - 计算订单总价（商品总价 + 运费 - 优惠金额）。
>   - 生成唯一订单号。
>   - 创建订单主记录，包含订单号、用户 ID、收货地址、支付方式、订单状态等信息。
>   - 创建订单商品明细，关联订单主记录和购物车项。
>   - 扣减商品库存（可选择预扣库存或支付成功后扣减）。
>   - 锁定优惠券（若使用），更新优惠券状态为已使用。
>   - 删除已结算的购物车项（或标记为已结算状态）。
>   - 更新购物车总数和总价。
>   - 根据用户选择的支付方式，生成支付链接或支付参数。
>   - 返回支付页面 URL 或跳转指令。
>
> ##### 3.3.9.4 输出
>
> - 订单确认页面：跳转到订单确认页面，显示订单详情、金额、支付方式等信息。
> - 订单 ID：生成的唯一订单标识符。

<a id="r-3-3-10"></a>

#### §3.3.10 订单管理-下单

[查看原 PDF（第 30 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=30)

> ##### 3.3.10.1 描述和优先级
>
> - 描述：下单功能负责将用户选择的商品转化为正式订单。系统会校验商品库存、价格、促销活动等信息，生成唯一订单号，扣减库存，并提供支付引导。支持多商品组合下单、优惠券应用及收货信息管理，确保订单数据的准确性和完整性。
> - 优先级：高
>
> ##### 3.3.10.2 输入
>
> - 商品 ID 列表；用户要购买的商品 ID 集合
> - 商品规格列表：每个商品对应的规格选项
> - 购买的数量列表：每个商品对应的购买数量
> - 收货地址 ID：用户选择的收货地址 ID（若使用已有地址）
> - 新增收获地址：用户手动填写的收货地址（若新增地址）
> - 店铺优惠券 ID：用户选择的店铺优惠券 ID
> - 订单备注：用户填写的订单备注
> - 本次不开具发票：本次不开具发票标识
> - 开具发票：用户选择的发票类型和填写的发票信息
> - 平台优惠券 ID：用户选择的平台优惠券 ID
> - 积分抵扣：用户是否使用积分抵扣标识及积分抵扣信息
> - 商品总价：使用完优惠券及积分抵后后计算的商品总价
> - 应付运费：运费总额
>
> ##### 3.3.10.3 操作
>
> - 验证用户登录状态，未登录则跳转登录页；
> - 校验商品 ID 有效性，检查商品是否存在且可销售（未下架、未锁定）；
> - 验证商品规格和数量的合法性；
> - 查询商品实时库存，校验库存是否满足购买需求；
> - 验证优惠券有效性（未过期、符合使用条件）；
> - 校验收货地址信息完整性（若新增地址，需格式验证）；
> - 遍历所有商品，检查可用库存是否满足购买数量；
> - 若任一商品库存不足，终止下单并返回错误提示；
> - 获取商品当前价格（考虑促销活动、会员折扣等）；
> - 计算商品小计（单价 × 数量）；
> - 应用优惠券，计算优惠金额；
> - 计算运费（根据商品重量、体积、收货地址等）；
> - 计算订单总价（商品总价 + 运费 - 优惠金额）；
> - 生成唯一订单号（格式：ORD+时间戳+随机数如 ORD202306151023456789）；
> - 创建订单主记录，包含订单号、用户 ID、收货地址、支付方式、订单状态（初始状态为 "待支付"）等信息；
> - 创建订单商品明细，关联订单主记录和商品信息（商品 ID、名称、规格、单价、数量、小计等）；
> - 扣减商品库存（支持预扣库存或支付成功后实扣）；
> - 锁定优惠券（若使用），更新优惠券状态为已使用；
> - 根据用户选择的支付方式，生成支付链接或支付参数；
> - 设置订单支付超时时间（默认 30 分钟）。
>
> ##### 3.3.10.4 输出
>
> - 支付链接：用于跳转到支付页面的链接或支付参数；
> - 订单 ID：生成的唯一订单标识符；
> - 订单信息：收获地址、商品名称、商品缩略图、商品价格、商品数量、订单编号、下单时间、配送方式、商品总额、商品运费、订单总额

<a id="r-3-4-3"></a>

#### §3.4.3 商品管理-属性管理

[查看原 PDF（第 53 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=53)

> ##### 3.4.3.1 描述和优先级
>
> - 描述：在商品管理模块中，属性管理功能承担着商品基础信息标准化的核心职责。该功能允许管理员定义商品的关键属性（如服装的颜色、电子设备的内存等）及对应的可选值，实现属性从创建、编辑到删除的全流程管理，并支持通过属性名称快速筛选查询。通过统一管理商品属性，为商品发布时的信息填写提供规范选项，确保不同商品的同类属性表述一致，提升商品信息的准确性和可比性，同时为用户筛选商品（如按颜色筛选红色商品）提供数据支撑，优化购物体验。
> - 优先级：高
>
> ##### 3.4.3.1 输入
>
> - 列表查询筛选
>   - 管理员在查询区域的 “属性名称” 输入框中输入文本（如 “颜色”“尺寸”），系统以此为条件进行模糊匹配，筛选出名称中包含该关键词的属性，支持中英文及数字输入，为可选输入项；
>   - 分页控制参数：系统默认每页展示 10 条属性记录，初始页码为 1。管理员可通过页面底部的分页组件调整页码或修改每页显示条数，系统接收这些参数后重新加载对应页的属性数据。
> - 新增/编辑
>   - 属性名称：在弹窗的 “属性名称” 输入框中填写，为必填项，最多可输入 20 个字符（含汉字、字母等），输入过程中实时显示剩余可输入字数（如 “还能输入 15 字”），用于明确属性的定义（如 “屏幕尺寸”“面料”）；
>   - 属性描述：在 “属性描述” 多行输入框中填写，为可选输入，最多可输入 30 个字符，用于补充说明属性的适用场景或含义（如 “指商品主体所使用的面料材质”）；
>   - 单个属性值：在 “添加属性值” 输入框中填写具体属性值（如 “纯棉”“128GB”），最多可输入 20 个字符，点击 “添加” 按钮后，该值被添加到属性值列表中，支持连续添加多个不同值（添加后输入框自动清空，可继续输入下一个值）；
>   - 属性 ID：编辑已有属性时，系统自动传入该属性的唯一标识。
>
> ##### 3.4.2.1 操作
>
> - 列表查询筛选
>   - 数据加载：页面加载完成后，调用查询属性列表接口，根据默认分页参数向服务器请求属性数据，表格展示属性列表。
>   - 筛选查询：管理员在查询框输入属性名称关键词并点击 “查询” 按钮，系统将关键词与分页参数结合，重新发起请求，表格更新为符合条件的属性数据；点击 “清空” 按钮，查询框内容被清空，表格恢复展示所有属性的默认分页数据。
>   - 分页操作：管理员点击分页组件的 “上一页”“下一页” 按钮或直接输入页码，系统更新页码参数并重新查询数据；调整每页显示条数（如从 10 条改为 20 条），系统更新 pageSize 参数并重新加载数据，确保表格展示当前设置下的属性记录。
> - 新增/编辑
>   - 新增属性：点击列表页 “新增” 按钮，系统打开属性弹窗（标题为 “新增”），弹窗内表单重置为初始状态（所有输入框为空，属性值列表为空），等待输入。
>   - 编辑属性：点击某属性后的 “编辑” 按钮，系统打开弹窗（标题为 “编辑”），同时调用接口获取该属性的详细数据（包括名称、描述、属性值列表等），并自动填充到弹窗的对应输入框中，供管理员修改。
>   - 添加属性值：在属性值输入框中输入内容后点击 “添加” 按钮，系统先校验输入内容不为空，再检查该值是否已在列表中（若已存在则先移除原记录），最后将新值添加到属性值列表
>   - 删除属性值：鼠标点击属性值列表中某值后的 “删除” 按钮，系统从列表中移除该属性值。
>   - 校验属性值：当属性值输入框失去焦点时，系统检查若该值为空，则弹出提示 “已创建的属性值不能为空！请重新创建”，并自动从列表中删除该空值记录。
>   - 属性保存操作   ：点击弹窗底部 “确认” 按钮，系统先校验表单数据：属性名称为空时，在输入框下方显示 “请输入属性名称” 提示；属性值列表为空时，弹出 “请至少创建一个属性值” 提示，阻止提交。校验通过后，若为新增属性，系统调用保存接口提交属性名称、描述、属性值列表等数据；若为编辑属性，调用更新接口提交包含数据 id 的完整数据。接口返回成功后，弹窗自动关闭，系统触发列表页数据刷新并在页面顶部显示 “操作成功” 提示；若接口返回失败，显示具体错误信息（如 “属性名称已存在”），弹窗保持打开状态。
>   - 弹窗关闭操作   ：点击弹窗 “取消” 按钮或右上角关闭图标，系统关闭弹窗，同时重置表单数据（清空所有输入框和属性值列表），避免下次打开时残留旧数据。
> - 删除
>   - 管理员点击某属性后的 “删除” 按钮，系统弹出确认对话框（内容为“确定要删除吗”），包含 “确认” 和 “取消” 按钮。
>   - 点击 “确认” 后，系统调用删除接口并传入该属性的id，调用删除属性接口；删除成功后，页面顶部显示 “操作成功” 提示，同时表格自动刷新，移除已删除的属性记录。
>
> ##### 3.4.2.1 输出
>
> - 列表
>   - 属性列表：以表格形式展示属性信息，包含三列：“属性名称” 列显示属性的名称；“属性值” 列以标签形式展示该属性下的所有属性值（如“红色蓝色”）；“操作” 列显示 “编辑” 和 “删除” 按钮
>   - 分页组件：展示总记录数、当前页码和每页条数选择器，支持分页交互。
>   - 查询区域：左侧为 “属性名称” 输入框和 “查询”“清空” 按钮，右侧为 “新增” 按钮。
> - 新增/编辑
>   - 新增及编辑弹窗页面展示属性名称、属性描述、属性值字段，弹窗底部展示 “取消” 和 “确认” 按钮，供管理员操作。

<a id="r-3-4-4"></a>

#### §3.4.4 商品管理-分类管理

[查看原 PDF（第 57 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=57)

> ##### 3.4.4.1 描述和优先级
>
> - 描述：商品分类管理功能是商城系统商品管理模块的核心功能，支持管理员对商品分类进行全生命周期管理。该功能以树形层级结构展示商品分类（支持多级分类，如一级、二级、三级分类），管理员可通过该功能完成分类的新增、编辑、删除操作，同时能对分类进行上架 / 下架状态调整。通过规范化的分类管理，确保商品归属清晰，不仅便于管理员在后台高效管理商品，也能帮助前端用户快速筛选和查找商品，提升整体购物体验。
> - 优先级：高
>
> ##### 3.4.4.2 输入
>
> - 列表查询
>   - 分类选择：管理员点击列表中的某一分类项，系统接收该分类的id和层级信息，用于加载其下一级分类数据，实现分类的层级浏览。
>   - 分页参数：系统默认分页参数为每页 10 条、第 1 页，用于控制分类数据的分页加载。
>   - 权限输入：系统校验管理员权限，仅拥有 “新增”“编辑”“删除” 权限的管理员，可看到对应的操作按钮并执行相关操作。
> - 新增/编辑
>   - 分类名称：管理员在文本输入框中填写分类名称，为必填项，最大长度255 个字符，用于标识分类的核心名称（如 “男装”“电子产品”）。
>   - 分类图片：通过图片上传组件上传图片，为必填项，一级分类建议尺寸为 510*80 像素，用于在前端展示分类的代表性图片。
>   - 分类图标：通过图片上传组件上传图标，为可选输入，用于在部分场景下简化展示分类。
>   - 排序序号：通过数字输入框设置，为非负整数（最小值为 0），用于确定同一层级分类的展示顺序，数值越小越靠前，默认值为 1。
>   - 上级分类：新增非一级分类时，管理员通过分类选择组件选择上级分类，系统接收选中分类的 Id，用于确定分类的层级关系；一级分类的 Id 默认为 0，无需输入。
>   - 分类层级：系统根据上级分类的层级自动计算，一级分类 level=0，二级分类 level=1，以此类推，无需管理员手动输入
>   - 分类 ID：编辑模式下，系统自动传入当前分类的唯一标识，作为更新数据的依据；新增模式下，该值默认为 0。
>   - 状态：默认值为 “1（上架）”，编辑模式下继承原分类的状态，可通过列表页的上架 / 下架操作调整，弹窗中不直接输入。
> - 删除
>   - 分类 id
>
> ##### 3.4.4.3 操作
>
> - 列表查询
>   - 分类加载与展示：   页面初始化时，调用查询分类列表接口，根据默认分页参数查询分类数据，将数据转换为树形结构返回至前端展示；管理员点击某一分类项加载其下一级分类数据，更新列表展示。
>   - 上架：当分类状态为 “0（下架）” 时，管理员点击 “上架” 按钮，系统弹出确认对话框，提示 “是否确认上架当前分类？”；确认后，调用更新分类状态方法，将分类状态更新为 1，同时刷新列表展示。
>   - 下架：当分类状态为 “1（上架）” 时，管理员点击 “下架” 按钮，系统弹出确认对话框，提示 “下架当前分类后，当前分类下的所有商品也将被下架，是否确认下架当前分类？”；确认后，调用更新分类状态方法，将分类状态更新为 0，同时刷新列表展示。
> - 新增/编辑
>   - 新增：管理员点击列表页 “新增” 按钮，页面弹出新增分类弹窗，表单重置为初始状态。
>   - 编辑：管理员点击某分类的 “编辑” 按钮，系统传入该分类的 id，调用接口获取分类数据并填充至表单，同时根据分类层级决定是否显示上级分类选择栏。
>   - 新增非一级分类时，管理员点击 “选择分类” 按钮，系统打开分类选择弹窗，在弹窗中选择上级分类。
>   - 表单校验：系统校验分类名称和分类图片为必填项，未填写则在对应字段下方显示错误提示（如 “分类名称不能为空”“分类图片不能为空”）。
>   - 提交操作：   新增提交：校验通过后，系统调用保存接口提交表单数据，成功后弹窗关闭，列表刷新；编辑提交：校验通过后，系统调用更新接口提交表单数据，后端更新对应数据，成功后弹窗关闭，列表刷新。
>   - 弹窗关闭操作：管理员点击 “取消” 按钮或弹窗右上角关闭图标，系统关闭弹窗，同时重置表单数据，避免下次打开时残留旧数据。
> - 删除
>   - 管理员点击某分类的 “删除” 按钮，系统弹出确认对话框，提示 “确定要删除吗”；确认后，调用删除分类方法，传入该分类的 Id 执行删除操作，删除成功后显示 “操作成功” 提示，并重新加载分类列表。
>
> ##### 3.4.4.4 输出
>
> - 列表
>   - 以层级列表形式展示分类，每个分类项包含分类名称、状态标签（“正常” 显示默认标签，“下架” 显示红色标签），以及 “编辑”“上架/ 下架”“删除” 操作按钮；
>   - 支持多级分类浏览，点击某一分类后，右侧展示其下一级分类，未选中分类时默认展示一级分类；
>   - 无分类数据时，显示 “暂无数据” 提示。
> - 新增/编辑
>   - 新增及编辑弹窗页面展示分类名称、分类图片、分类图标、上级分类、排序序号字段

<a id="r-3-4-5"></a>

#### §3.4.5 商品管理-商品列表

[查看原 PDF（第 60 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=60)

> ##### 3.4.5.1 描述和优先级
>
> - 描述：商品列表功能是商城系统商品管理模块的核心功能之一，用于实现对商品的集中管理与操作。该功能以表格形式展示商品的详细信息，包括商品名称、当前价、市场价、累计销量、库存、序号、状态等，并支持通过多种条件筛选商品，可按商品状态（全部、在售中、已售罄、已下架）快速切换展示内容。
> - 优先级：高
>
> ##### 3.4.5.2 输入
>
> - 列表查询筛选
>   - 商品编码：在对应输入框中填写商品编码，用于精准筛选特定编码的商品，为可选输入；
>   - 商品名称：在输入框中填写商品名称关键词，支持模糊查询，用于筛选名称中包含该关键词的商品，为可选输入；
>   - 分类：通过级联选择器选择商品分类，可选择一级或二级分类，系统根据选中的分类 ID 筛选对应分类下的商品；
>   - 累计销量范围：在两个数字输入框中分别填写销量的起始值和结束值，用于筛选销量在该范围内的商品，为可选输入。；
>   - 当前价范围：在两个数字输入框中分别填写价格的起始值和结束值，系统将其转换为以分为单位（乘以 100）后进行筛选，用于筛选价格在该范围内的商品，为可选输入；
>   - 状态：通过单选按钮组选择商品状态，分别为 0（全部）、1（在售中）、2（已售罄）、3（已下架），用于筛选对应状态的商品，默认选中 “全部”。
> - 分页与排序
>   - 分页：默认每页显示 10 条商品数据。管理员可通过分页组件调整每页显示条数（可选 10、20、50、100）和当前页码，系统接收这些参数进行分页查询；
>   - 排序：支持按当前价、市场价、累计销量、库存、序号、创建时间进行排序，通过点击表格列标题触发排序，系统接收排序字段和排序方式（升序为 1，降序为 0），用于对商品列表进行排序展示；
> - 编辑
>   - 商品名称：在修改弹窗的文本输入框中填写新的商品名称，用于更新商品名称，为必填输入。；
>   - 商品价格：在价格修改弹窗的输入框中填写新价格（支持多规格商品分别填写），系统将其转换为以分为单位（乘以 100）后存储，为必填输入；
>   - 商品库存：在库存修改弹窗的输入框中填写新库存（支持多规格商品分别填写），新库存需大于或等于原库存，为必填输入；
>   - 序号：在序号修改弹窗的数字输入框中填写新序号，用于调整商品的展示顺序，为必填输入。
> - 上架/下架/删除：
>   - 商品 id。
>
> ##### 3.4.5.3 操作
>
> - 筛选与查询
>   - 条件搜索：管理员填写筛选条件后，点击 “查询” 按钮，将筛选条件与分页参数结合，调用接口查询商品列表数据并更新表格展示，同时将页码重置为 1。
>   - 状态切换：点击状态单选按钮（全部、在售中、已售罄、已下架），系统根据选中的状态更新筛选参数，重新查询并展示对应状态的商品列表。
> - 列表展示
>   - 列表加载：页面初始化时，调用商品列表接口，根据默认参数查询商品列表数据，加载完成后展示商品信息，包括商品图片、名称、价格、销量、库存等。
>   - 排序操作：点击表格列标题（当前价、市场价、累计销量、库存、序号、创建时间），系统根据点击的列确定排序字段，根据排序方向（升序 / 降序）确定排序方式，重新查询并展示排序后的商品列表。
> - 商品新增
>   - 点击 “发布新商品” 按钮，、跳转到商品发布页面，用于创建新商品
> - 商品编辑
>   - 点击商品操作列的 “编辑” 按钮，系统跳转到商品编辑页面，可对商品的详细信息进行修改
> - 商品上架/下架
>   - 点击商品操作列的 “上架” 或 “下架” 按钮，系统更新单个商品的状态，操作成功后刷新列表
> - 下架管理
>   - 对于状态为违规下架或等待审核的商品，点击 “下架管理” 按钮，系统打开下架管理弹窗，可查看下架原因并提交上架申请
> - 商品删除
>   - 点击商品操作列的 “删除” 按钮，删除该商品，操作成功后刷新列表
>
> ##### 3.4.5.4 输出
>
> - 列表
>   - 以表格形式展示商品列表，包含选择列、商品信息列（图片、名称）、当前价列、市场价列、累计销量列、库存列、序号列、状态列和操作列。其中，商品状态以标签形式展示（上架为默认标签、下架和违规下架为红色标签、等待审核为警告标签）
> - 新增/编辑
>   - 新增或编辑时，弹出对应的弹窗，页面展示商品名称、价格、库存、序号，弹窗中显示输入框和操作按钮，便于管理员快速新增、修改信息。

<a id="r-3-4-6"></a>

#### §3.4.6 商品管理-发布商品

[查看原 PDF（第 63 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=63)

> ##### 3.4.6.1 描述和优先级
>
> - 描述：发布商品功能用于支持管理员创建新商品并完成信息配置。该功能通过分步引导的方式，整合商品基本信息、销售属性与库存、商品详情等配置环节，实现商品从无到有的全流程创建
> - 优先级：高
>
> ##### 3.4.6.2 输入
>
> - 商品标题：在文本输入框中填写商品标题，格式要求为 “商品描述 + 属性”，用于前端展示商品名称，为必填项；
> - 商品卖点：在多行文本输入框中填写商品核心卖点，用于突出商品优势，为必填项；
> - 所属品牌：通过品牌选择组件选择商品所属品牌；
> - 商品排序：在数字输入框中填写排序序号，用于确定商品在列表中的展示优先级，为非必填项，默认无值，最大值为 32767，仅允许输入数字；
> - 商品主图：通过图片上传组件上传商品主图，作为商品的核心展示图片，为必填项；
> - 商品轮播图：通过多图上传组件上传轮播图片，最多可上传 9 张，支持拖动排序，建议尺寸为 800*800 像素，用于在商品详情页展示商品多角度信息，为必填项；
> - 基本属性输入：根据所选分类自动加载对应的基本属性列表，管理员需填写属性值，其中带*标识的重要属性为必填项。属性值支持下拉选择或手动输入；
> - 平台分类：通过分类选择组件选择商品所属的平台分类，用于确定商品的平台分类归属，为必填项；
> - 店铺分类：通过分类选择组件选择商品所属的店铺分类，用于确定商品的店铺分类归属，为必填项；
> - 销售属性：添加销售属性（如颜色、尺寸），最多支持添加 2 个属性，第一个属性可上传属性图片；
> - 销售价：为每个 SKU 填写销售价格，需大于 0，为必填项，系统自动计算所有 SKU 中的最低销售价作为商品市场价；
> - 市场价：为每个 SKU 填写市场参考价，为非必填项，系统自动计算所有 SKU中的最低市场价；
> - 库存：为每个 SKU 填写库存数量，需为非负整数，为必填项，系统自动累加所有 SKU 的库存得到总库存。
> - 商品详情：编辑商品详情内容，支持富文本格式，可插入图片、文字、表格等元素，用于详细描述商品特征、使用方法等信息，为非必填项。
>
> ##### 3.4.6.3 操作
>
> - 管理员填写商品表单数据，点击“立即发布”按钮
> - 表单校验：验证必填项是否完整（如标题、卖点、主图、轮播图、分类、属性、价格、库存等）。
> - 数据格式化：转换价格单位（元→分）、整合 SKU 数据、处理属性值格式。
> - 接口提交：调用保存接口提交商品数据，成功后显示 “操作成功” 提示，并跳转至商品列表页。
> - 点击 “重置” 按钮，清空已输入的表单数据（分类、标题、卖点、图片、属性等），恢复初始状态。
>
> ##### 3.4.6.4 输出
>
> - 发布商品表单
>   - 校验提示：当输入信息不完整或不符合规则时（如未填必填项、价格小于 0、库存为负），系统在对应输入区域附近显示错误提示（如 “请输入商品标题”“商品销售价格必须大于 0”）。
>   - 操作反馈：   图片上传成功后，预览区域显示上传的图片；上传失败时显示错误提示；选择分类或品牌后，表单中实时展示选中的分类路径或品牌信息；填写 SKU 价格和库存时，系统实时更新总库存和最低价格的显示。
> - 列表
>   - 商品发布成功后，系统自动跳转至商品列表页，展示包含新发布商品的列表数据，管理员可在列表页对商品进行后续操作（如编辑、上架、下架等）

<a id="r-3-5-4"></a>

#### §3.5.4 商品管理-属性管理

[查看原 PDF（第 80 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=80)

> ##### 3.5.4.1 描述和优先级
>
> - 描述：商品属性管理是平台管理模块中用于对商品属性进行全生命周期管理的核心功能，涵盖属性的新增、编辑、删除及列表展示等操作。该功能通过严格的表单校验确保属性信息完整有效，通过属性类型区分实现不同属性的差异化管理，通过关联分类实现基本属性与商品分类的绑定，通过属性值管理丰富属性内容，最终为商品提供规范、统一的属性标准，助力商品的展示、搜索与筛选，提升用户购物体验和平台商品管理效率。
> - 优先级：高
>
> ##### 3.5.4.2 输入
>
> - 列表
>   - 搜索
>   - 属性名称：在列表页的搜索框中输入，用于模糊查询符合名称条件的商品属性，为非必填项，输入后点击 “查询” 按钮触发搜索
>   - 分页
>   - 页码：通过列表页底部的分页组件设置，默认值为 1，可通过页码按钮切换或直接输入正整数指定，用于控制展示第几页的商品属性数据。
>   - 每页条数：通过分页组件的下拉选择器选择，默认值为 10，可选值通常包括 10、20、50 等，用于控制每页展示的商品属性数量
> - 新增/编辑
>   - 属性名称：在弹窗的文本输入框中填写，作为属性的核心标识，为必填项，表单校验规则要求不为空，触发时机为输入框失焦，提示信息为 “请输入属性名称”，最大长度为 20 字并显示字数限制。
>   - 属性描述：在弹窗的文本域中填写，用于描述属性相关信息，为非必填项，最大长度为 30 字并显示字数限制，提示信息为 “请输入新增属性的相关描述，30 字以内”。
>   - 属性类型：隐含输入参数，用于区分属性类型，默认为 1（基本属性），0 表示销售属性，1 表示基本属性，不同类型对应不同的配置项（如基本属性需配置是否搜索、关联分类等）。
>   - 是否需要搜索：当属性类型为 1（基本属性）时，通过弹窗的单选按钮组选择，可选值为 0（不需要）和 1（需要），用于设置该属性是否作为搜索参数，为非必填项。
>   - 关联分类：通过弹窗的分类选择组件选择，支持多选，用于将基本属性与商品分类绑定，为必填项，至少选择一个分类，否则提交时提示 “请至少选择一个分类”。
>   - 属性值：在弹窗的属性值输入区域添加，通过输入框填写属性值内容后点击 “添加” 按钮添加，为必填项（当属性类型为基本属性且需要搜索时），至少添加一个属性值，否则提交时提示 “请至少创建一个属性值”，每个属性值最大长度为 20 字并显示字数限制，支持编辑和删除操作，且不可重复（重复时提示 “属性值重复”）。
>   - 属性id：编辑时由列表页传入，作为属性的唯一标识，用于定位待修改的属性数据；新增时默认为 0，无需手动输入，由系统自动生成。
> - 删除
>   - 属性 id
>
> ##### 3.5.4.3 操作
>
> - 列表
>   - 页面初始化时，调用查询属性列表接口，根据默认分页参数和搜索条件加载商品属性列表数据。
>   - 点击搜索按钮或分页参数变更时，系统重新调用查询属性列表接口，根据最新参数加载对应属性数据并更新表格。
> - 新增/编辑
>   - 新增属性时，打开弹窗，重置表单数，弹窗标题为 “创建”，属性值列表为空，属性类型默认为基本属性；
>   - 编辑属性时，传入属性 ID，打开弹窗后获取属性详情，将数据回显到表单，同时回显关联的分类信息，弹窗标题为 “编辑”；
>   - 添加属性值：在属性值输入框中填写内容后点击 “添加” 按钮，若输入为空则提示 “添加属性值为空”，若与已有属性值重复则删除重复项并提示 “属性值重复”，否则添加到属性值列表；
>   - 编辑属性值：点击属性值列表中的输入框进行编辑，若编辑后为空则提示 “已创建的属性值不能为空！请重新创建” 并删除该属性值；
>   - 删除属性值：点击属性值后的 “删除” 按钮，从属性值列表中移除该属性值；
>   - 选择分类：当属性类型为基本属性时，点击分类选择区域的相关按钮，打开分类选择弹窗调用分类选择组件初始化组件；
>   - 删除关联分类：点击关联分类后的删除按钮，从关联分类列表中移除该分类信息；
>   - 点击弹窗的 “确认” 按钮，首先触发表单校验，检查属性名称等必填项是否填写；
>   - 校验通过后，若属性类型为基本属性，检查是否至少关联一个分类（未关联则提示 “请至少选择一个分类”）；若属性类型为基本属性且需要搜索，检查是否至少添加一个属性值（未添加则提示 “请至少创建一个属性值”）；
>   - 上述检查通过后，新增属性时调用保存接口，编辑时调用更新接口，提交属性信息数据；
>   - 操作成功后，显示 “操作成功” 提示，关闭弹窗刷新数据，并重置表单；
>   - 取消操作：在弹窗中点击 “取消” 按钮或关闭弹窗，重置表单数据，不保存任何输入或修改内容；
>   - 关闭弹窗操作：点击弹窗关闭按钮，重置表单数据。
> - 删除
>   - 点击列表页操作列的 “删除” 按钮弹出确认对话框，提示 “确定要删除吗？”，用户确认后调用接口删除该属性
>
> ##### 3.5.4.4 输出
>
> - 列表
>   - 属性信息展示   ：表格展示创建时间、更新时间、属性名称、是否需要搜索、属性类型、操作列：展示 “编辑” 和 “删除” 按钮，按钮的显示受权限控制。
>   - 分页展示：底部显示分页组件，展示总记录数、当前页码和每页条数选择器。
> - 新增/编辑
>   - 校验提示：属性名称未填写时，输入框下方显示 “请输入属性名称” 的错误提示；属性值操作不符合要求时，显示相应提示（如 “添加属性值为空”“属性值重复” 等）；提交时关联信息不符合要求时，显示相应提示（如 “请至少选择一个分类”“请至少创建一个属性值” 等）。
>   - 成功提示：新增或编辑属性成功后，显示 “操作成功” 提示，关闭弹窗后刷新列表。
>   - 失败提示：操作失败时（如网络错误、数据格式错误），显示相应的错误提示信息，说明失败原因，弹窗不关闭，方便管理员修正后重新提交。
> - 删除
>   - 成功提示：删除成功后，显示 “操作成功” 提示，自动刷新列表。
>   - 确认提示：删除前弹出确认框，明确提示 “确定要删除吗？”，避免误操作。

<a id="r-3-5-5"></a>

#### §3.5.5 商品管理-品牌管理

[查看原 PDF（第 84 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=84)

> ##### 3.5.5.1 描述和优先级
>
> - 描述：品牌管理是商品管理模块中对品牌全生命周期进行管理的核心功能，涵盖品牌的新增、编辑、删除、状态切换（上架 / 下架）及列表展示等操作。该功能通过表单校验确保品牌名称、logo、首字母等关键信息完整有效，通过排序机制控制品牌的展示优先级，通过状态管理实现品牌的灵活上下线，通过关联分类功能实现品牌与商品分类的精准对接，最终为前端提供规范的品牌数据，助力商品的分类展示与用户检索，提升用户购物体验和平台商品管理效率。
> - 优先级：高
>
> ##### 3.5.5.2 输入
>
> - 列表
>   - 页码：通过列表页底部的分页组件设置，默认值为 1，可通过页码按钮切换或直接输入正整数指定，用于控制展示第几页的品牌数据；
>   - 每页条数：通过分页组件的下拉选择器选择，默认值为 10，可选值通常包括 10、20、50 等，用于控制每页展示的品牌数量。
> - 新增/编辑
>   - 品牌名称：在弹窗的文本输入框中填写，作为品牌的核心标识，为必填项，表单校验规则要求不为空，否则提示 “品牌名称不能为空”，触发时机为输入框失焦；
>   - 品牌描述：在弹窗的文本域中填写，用于描述品牌相关信息，为非必填项，最大长度为 30 字并显示字数限制，提示信息为 “请输入品牌描述”；
>   - 品牌 logo 图片：通过弹窗的图片上传组件上传，作为品牌的视觉标识，为必填项，表单校验规则要求不为空，否则提示 “logo 图片不能为空”；
>   - 检索首字母：在弹窗的文本输入框中填写，用于品牌检索，为必填项，表单校验规则要求为单个大写英文字母，否则提示 “首字母必须为大写英文字母”，且不能为空（提示 “首字母不能为空”）；
>   - 排序：在弹窗的数字输入框中输入，用于确定品牌的展示优先级，数值越小排序越靠前，为非必填项，默认值为 0，仅允许输入非负整数；
>   - 关联分类：通过弹窗的分类选择组件选择，支持多选，用于将品牌与商品分类绑定，为非必填项（但实际业务中通常需至少关联一个分类），可通过 “选择分类” 按钮打开分类选择组件选择分类，系统接收选中分类的id；
>   - 品牌 ID：编辑、删除和状态切换品牌时，由系统从列表页自动传入，作为品牌的唯一标识，用于定位待操作的品牌数据；新增品牌时无需输入，由系统自动生成；
>   - 状态：状态切换时，由系统根据当前状态自动切换（当前为 0 时切换为1，当前为 1 时切换为 0），无需手动输入，用于控制品牌的上下线状态（1：正常 / 上架，0：下架）。
> - 删除
>   - 品牌 id
>
> ##### 3.5.5.3 操作
>
> - 列表
>   - 页面初始化时，调用查询品牌列表接口，根据默认分页参数调用接口加载品牌列表数据；
>   - 当分页参数发生变更（如切换页码、修改每页条数）时，触发分页事件，系统重新调用查询品牌列表接口方法加载对应页的品牌数据并更新表格展示。
> - 新增/编辑
>   - 新增品牌时，打开弹窗，重置表单数据，弹窗标题为 “创建”；
>   - 编辑品牌时，传入品牌 ID，打开弹窗后调用接口获取品牌详情，将数据回显到表单，同时回显关联的分类信息，弹窗标题为 “编辑”；
>   - 选择分类：点击分类选择区域的相关按钮，打开分类选择弹窗调用分类选择组件初始化组件；
>   - 确认关联分类：在分类选择弹窗中选中分类后，获取选中分类信息并添加到关联分类列表；
>   - 删除关联分类：点击关联分类后的删除按钮，从关联分类列表中移除该分类信息；
>   - 点击弹窗的 “确认” 按钮，首先设置相关按钮状态防止重复提交，然后触发表单校验，检查品牌名称、logo、首字母等必填项是否符合要求，未通过则显示相应错误提示；
>   - 校验通过后，新增品牌时调用保存接口，编辑时调用更新接口，提交品牌信息数据；
>   - 操作成功后，显示 “操作成功”，关闭弹窗后刷新列表数据；失败则显示错误提示；
>   - 取消操作：在弹窗中点击 “取消” 按钮或关闭弹窗，重置表单数据，不保存任何输入或修改内容。
> - 上架/下架
>   - 点击列表页操作列的 “上架” 或 “下架” 按钮，当品牌状态为下架时显示“上架” 按钮，点击后按钮后将状态切换为上架；当品牌状态为“上架”时显示 “下架” 按钮，点击按钮后将状态切换为 下架，操作前弹出确认对话框提示 “是否确认上架 / 下架当前品牌？”
> - 删除
>   - 点击列表页操作列的 “删除” 按钮，弹出确认对话框，提示 “确定要删除吗？”，用户确认后调用接口删除该品牌。
>
> ##### 3.5.5.4 输出
>
> - 列表
>   - 品牌信息展示   ：表格展示、创建时间、更新时间、品牌名称、品牌描述、品牌 logo 图片、检索首字母   、排序、状态、操作列；
>   - 分页展示：底部显示分页组件，展示总记录数、当前页码和每页条数选择器。
> - 新增/编辑
>   - 校验提示：品牌名称未填写时，输入框下方显示 “品牌名称不能为空” 的错误提示；logo 未上传时，显示 “logo 图片不能为空” 的错误提示；首字母不符合要求时，显示 “首字母必须为大写英文字母” 或 “首字母不能为空” 的错误提示。
>   - 输入辅助：品牌描述输入框显示字数限制；排序输入框限制只能输入非负整数，并提供加减按钮方便调整数值；分类选择组件支持直观的分类添加与删除操作。
>   - 成功提示：新增或编辑品牌成功后，显示 “操作成功” 提示关闭弹窗后刷新列表。
>   - 失败提示：操作失败时（如网络错误、数据格式错误），显示相应的错误提示信息，说明失败原因，弹窗不关闭，方便管理员修正后重新提交。

<a id="r-3-5-6"></a>

#### §3.5.6 商品管理-分类管理

[查看原 PDF（第 88 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=88)

> ##### 3.5.6.1 描述和优先级
>
> - 描述；分类管理是商品管理模块中对商品分类进行层级化管理的核心功能，支持分类的新增、编辑、删除、状态切换（上架 / 下架）及层级化列表展示等操作。该功能通过严格的表单校验确保分类信息完整有效，通过层级结构清晰展示分类间的父子关系，通过状态管理实现分类的灵活上下线，通过排序机制控制分类的展示优先级，最终为商品提供规范的分类体系，助力商品的分类展示与用户浏览，提升用户购物体验和平台商品管理效率。
> - 优先级；高
>
> ##### 3.5.6.2 输入
>
> - 列表
>   - 一级分类索引：点击一级分类时传入，用于定位并展开对应的二级分类列表，无需手动输入，由系统自动获取当前点击的一级分类索引。
>   - 二级分类索引：点击二级分类时传入，用于定位并展开对应的三级分类列表，无需手动输入，由系统自动获取当前点击的二级分类索引。
>   - 分类 ID：编辑、删除和状态切换分类时，由系统从列表页自动传入，作为分类的唯一标识，用于定位待操作的分类数据；新增分类时无需输入，由系统自动生成。
>   - 状态：状态切换时，由系统根据当前状态自动切换（当前为 0 时切换为1，当前为 1 时切换为 0），无需手动输入，用于控制分类的上下线状态（1：正常 / 上架，0：下架）。
> - 新增/编辑
>   - 分类名称：在弹窗的文本输入框中填写，作为分类的核心标识，为必填项，表单校验规则要求不为空，否则提示 “分类名称不能为空”，触发时机为输入框失焦，最大长度为 255 字；
>   - 分类图片：通过弹窗的图片上传组件上传，作为分类的视觉标识，为必填项，表单校验规则要求不为空，否则提示 “分类图片不能为空”；
>   - 分类图标：通过弹窗的图片上传组件上传，作为分类的小图标，为非必填项，无强制校验规则；
>   - 排序：在弹窗的数字输入框中输入，用于确定分类的展示优先级，数值越小排序越靠前，为非必填项，默认值为 1，仅允许输入非负整数；
>   - 上级分类：通过弹窗的分类选择组件选择，用于建立分类间的父子关系，为非必填项（一级分类无需上级分类），可通过 “选择分类” 按钮打开分类选择组件选择，系统接收选中分类的父id；
>   - 分类 ID：编辑分类时，由系统从列表页传入，用于定位待编辑的分类数据；新增分类时默认为 0，无需手动输入，由系统自动生成；
>   - 层级：由系统根据上级分类自动计算（无上级分类时为 0，有一级上级时为 1，有二级上级时为 2），无需手动输入，用于标识分类的层级；
>   - 路径：由系统根据分类的层级关系自动生成，记录分类的层级路径，无需手动输入，用于快速定位分类位置。
>
> ##### 3.5.6.3 操作
>
> - 列表
>   - 页面初始化时，调用接口加载分类列表数据，加载完成后将数据转换为三级层级结构；
>   - 当执行新增、编辑、删除、状态切换等操作后刷新分类列表数据；
>   - 展开二级分类：点击一级分类的名称区域，根据一级分类索引获取对应的二级分类列，并记录当前一级分类 ID；
>   - 展开三级分类：点击二级分类的名称区域，根据二级分类索引获取对应的三级分类列表，并记录当前二级分类 ID。
> - 新增/编辑
>   - 新增分类时，打开弹窗，重置表单数据，弹窗标题为 “创建”，默认上级分类为一级分类；
>   - 编辑分类时，传入分类 ID，打开弹窗后调用接口获取分类详情，将数据回显到表单，同时根据分类层级设置是否显示上级分类栏，弹窗标题为“编辑”；
>   - 选择上级分类：点击分类选择区域的 “选择分类” 按钮，打开分类选择弹窗，调用分类选择组件；
>   - 确认上级分类：在分类选择弹窗中选中上级分类后，，获取选中分类的名称和 ID，记录上级分类 ID，并更新选中分类名称列表；
>   - 点击弹窗的 “确认” 按钮，首先触发表单校验，检查分类名称、分类图片等必填项是否符合要求，未通过则显示相应错误提示；
>   - 校验通过后，系统自动计算分类层级，新增分类时调用保存接口，编辑时调用更新接口，提交分类信息数据；
>   - 操作成功后，显示 “操作成功” 提示，关闭弹窗刷新数据；失败则显示错误提示；
>   - 取消操作：在弹窗中点击 “取消” 按钮或关闭弹窗，重置选中分类列表和相关状态变量，不保存任何输入或修改内容
> - 上架/下架
>   - 点击列表页操作列的 “上架” 或 “下架” 按钮，当分类状态为 下架时显示 “上架” 按钮，点击后将状态切换为上架；当分类状态为上架时显示 “下架” 按钮，点击后将状态切换为下架，操作前弹出确认对话框提示 “是否确认上架 / 下架当前分类？”
>
> ##### 3.5.6.4 输出
>
> - 列表
>   - 分类信息展示   ：以三级层级结构（一级、二级、三级）展示分类数据，每个层级以列表形式呈现，包括：   分类名称、状态、操作列
> - 新增/编辑
>   - 校验提示：分类名称未填写时，输入框下方显示 “分类名称不能为空”的错误提示；分类图片未上传时，显示 “分类图片不能为空” 的错误提示;
>   - 输入辅助：分类名称输入框显示最大字数限制；一级分类的分类图片上传区域显示推荐尺寸（510*80）；排序输入框限制只能输入非负整数，并提供加减按钮方便调整数值;
>   - 成功提示：新增或编辑分类成功后，显示 “操作成功” 提示,并刷新列表;
>   - 失败提示：操作失败时（如网络错误、数据格式错误），显示相应的错误提示信息，说明失败原因，弹窗不关闭，方便管理员修正后重新提交。
> - 删除
>   - 删除、状态切换操作前弹出确认框，明确提示操作内容，避免误操作;
>   - 删除、状态切换操作成功后，显示 “操作成功” 提示,自动刷新列表。

<a id="r-3-5-7"></a>

#### §3.5.7 商品管理-商品列表

[查看原 PDF（第 91 页起，插图见原页）](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=91)

> ##### 3.5.7.1 描述和优先级
>
> - 描述：商品列表功能是商品管理模块的核心功能之一，用于集中展示、查询、筛选和管理平台上的所有商品信息。该功能通过表格形式呈现商品数据，支持多条件组合查询、商品状态筛选、表格排序、分页浏览等操作，同时提供查看商品详情和删除商品的功能入口。 用户可通过商品编码、名称、分类、价格范围、销量范围等条件精准定位目标商品，也可通过切换 “全部”“在售中”“已售罄”“已下架” 等状态快速筛选不同状态的商品
> - 优先级：高
>
> ##### 3.5.7.2 输入
>
> - 筛选条件
>   - 商品编码：在筛选条件的文本输入框中填写，用于根据商品编码精确查询商品，为非必填项，无长度限；
>   - 商品名称：在筛选条件的文本输入框中填写，用于根据商品名称模糊查询商品，为非必填项；
>   - 平台分类：通过级联选择器选择，支持选择一级、二级或三级分类，用于筛选属于该分类下的商品。选择后，系统会根据选择的分类层级，分别将分类 ID 存入一级、二级、三级参数参与查询；
>   - 累计销量范围：通过两个数字输入框分别输入销量的起始值和结束值，用于筛选销量在该范围内的商品，为非必填项，仅允许输入 0-100000 的整数；
>   - 当前价范围：通过两个数字输入框分别输入价格的起始值和结束值，用于筛选价格在该范围内的商品，为非必填项，仅允许输入 0-100000 的数字。
>   - 商品状态：通过单选按钮组选择，可选值为全部、在售中、已售罄、已下架，用于筛选对应状态的商品，为必填项，默认值为全部。
> - 分页
>   - 页码：通过分页组件的页码选择器输入或点击页码按钮切换，用于指定当前展示的页码，默认值为 1，最小值为 1，最大值为总页数（pages）；
>   - 每页条数：通过分页组件的每页条数选择器选择，可选值为 10、20、50、100，用于指定每页展示的商品数量，默认值为 10。
> - 排序
>   - 排序字段：点击表格中支持排序的列标题（当前价、市场价、累计销量、库存、序号）触发排序；
>   - 排序方式：点击排序字段列标题时，切换排序方式，可选值为升序和降序。
>
> ##### 3.5.7.3 操作
>
> - 筛选与查询
>   - 在各筛选条件输入框中填写或选择相应内容（商品编码、名称、分类、价格范围、销量范围等）；
>   - 点击 “查询” 按钮，将输入的筛选条件进行整理（如价格单位转换、非空处理等），构建查询参数，并重置页码为 1，加载商品列表数据；
>   - 点击状态单选按钮组（“全部”“在售中”“已售罄”“已下架”）重置页码为 1，调用查询商品列表方法加载对应状态的商品列表。
> - 列表加载
>   - 初始加载：加载商品列表数据和商品分类数据，用于初始化页面展示；
>   - 数据刷新：执行查询、分页切换、排序等操作后，均调用查询商品列表方法，重新请求后端接口获取商品数据，更新表格展示内容；
>   - 分类数据加载：获取分类数据，转换为树形结构后用于分类筛选的级联选择器。
> - 排序
>   - 点击表格中支持排序的列标题（如 “当前价”“累计销量”）获取排序字段和排序方式；
>   - 根据排序字段和方式，构建对应的排序查询参数，重置页码为 1，加载排序后的商品列表。
> - 分页
>   - 每页条数切换：在分页组件中选择每页展示的条数（10、20、50、100），重置页码为 1，加载新分页参数下的商品列表；
>   - 页码切换：点击分页组件的页码按钮或通过页码输入框输入页码，加载对应页码的商品列表
> - 查看商品详情
>   - 点击表格操作列的 “查看详情” 按钮，打开商品详情弹窗，调用详情接口加载数据展示商品详情信息。
> - 删除商品
>   - 点击表格操作列的 “删除” 按钮，获取当前商品的spuId，弹出确认对话框，提示 “是否确认删除该商品？”；
>   - 用户点击 “确定” 后，调用删除接口删除商品；点击 “取消” 则取消删除操作；
>   - 删除成功后，显示 “商品删除成功” 提示，刷新商品列表；删除失败则显示相应错误提示。
>
> ##### 3.5.7.4 输出
>
> - 列表：商品列表表格展示查询结果，包括以下核心信息：   商品信息、商品名称、当前价、市场价、累计销量、库存、序号、商品状态、操作列。
> - 分页：分页组件展示总条数、当前页码、每页条数选择器等信息。
> - 排序：表格中正在排序的列标题会显示排序图标（升序或降序），直观反映当前的排序字段和排序方式。

### 设计正文原文（同一章节仅收录一次）

<a id="d-3-3-2"></a>

#### §3.3.2 商品浏览-分类界面定义

[查看原 PDF（第 29 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=29)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 顶部区域搜索栏：呈现 “搜索你想购买的商品或者店铺” 提示文案的输入框，用于接收用户输入的搜索关键词，支持商品、店铺维度的检索 ；
>   - 左侧分类导航区：以垂直列表形式展示多级分类，包含 “美妆护肤”“数码办公”“服装鞋包”“运动户外”“智能家电”“日常百货”“虚拟商品分类” “农产品”“家居生活”“潮流美妆” 等分类项，清晰划分商品品类，引导用户浏览；
>   - 右侧分类头部广告：展示与 “美妆护肤” 分类相关的横幅广告，传递品类活动、热门推荐等信息，含跳转链接；
>   - 右侧二级分类及商品推荐：展示二级分类下所属商品列表；
>   - 底部导航栏：固定于页面底部，由 “首页”“分类”“直播”“购物车”“我的” 图标 + 文字组成，“购物车” 标签显示商品数量，支持快速切换核心功能模块。
> - 界面功能：
>   - 左侧多级分类列表，实现商品品类的分层梳理与展示，帮助用户快速定位目标商品所属大品类、细分品类，缩短商品查找路径；
>   - 搜索功能：顶部搜索栏支持用户输入关键词，覆盖 “商品名称、店铺名称” 等检索维度，突破分类浏览限制，满足用户精准查找需求，提升商品、店铺触达效率；
>   - 商品展示与引导功能：右侧内容区结合分类头部广告、二级分类推荐、商品缩略图，构建 “品类推广 - 子品类浏览 - 商品预览” 的展示路径，通过视觉化、场景化的内容呈现，激发用户浏览兴趣，引导用户深入查看商品详情，促进交易转化；
>   - 底部导航栏：覆盖平台核心功能（首页、分类、直播、购物车、个人中心 ），支持用户在不同业务模块间快速切换，“购物车” 数量动态更新，强化购物车功能的便捷访问与状态提醒。
> - 界面操作：
>   - 一级分类切换：点击左侧不同一级分类，右侧内容区同步切换为对应分类的广告、二级分类及商品推荐，实时刷新页面内容；
>   - 二级分类点击：点击右侧二级分类，跳转至对应子品类的商品列表页，展示更丰富的商品集合，支持筛选、排序等进一步操作。
>   - 搜索操作输入与触发：在顶部搜索栏录入关键词（如商品名、店铺名 ），点击搜索栏右侧搜索图标或按下回车键，发起搜索请求，页面跳转至搜索结果页，展示匹配的商品、店铺信息。
>   - 分类头部广告点击：点击广告横幅，跳转至广告关联页面，查看详细推广内容与参与活动。
>   - 底部导航操作标签切换：点击底部 “首页”“直播”“购物车”“我的”标签，跳转至对应功能页面。

<a id="d-3-3-4"></a>

#### §3.3.4 商品浏览-详情界面定义

[查看原 PDF（第 33 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=33)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 商品基础信息
>   - 商品主图：展示商品的高清包装图，支持点击放大查看细节或滑动切换多图 ；
>   - 商品标题：清晰传达商品名称与核心属性 ；
>   - 价格信息：原价、当前售价、库存提示，以及会员专属价；
>   - 交互按钮：“分享”“收藏” 功能，便于用户传播商品或标记心仪商品；“领券”“优惠” 模块，展示满减、折扣等营销信息，点击可查看规则或领取优惠券 。
>   - 购买配置信息
>   - 商品规格：支持调整商品数量、选择规格，明确购买基础信息；
>   - 配送方式：提供 “快递配送”“同城配送”“门店自提” 选项，快递配送需展示配送地址，门店自提需关联门店信息。
>   - 评价与店铺信息
>   - 评价标签：“评价” 标签下展示评价统计、评价分类（全部、好评、中评、差评、有图 ），默认展示部分评价，点击 “查看全部评价” 可进入完整评价列表页；
>   - 店铺信息：显示店铺名称、属性（自营 ）、关注人数，“进店逛逛”按钮可跳转店铺首页。
>   - 商品详情区
>   - 展示商品的详细介绍，含商品图、文字说明，补充商品功效、使用方法、成分等信息，辅助用户全面了解商品 。
>   - 顶部固定操作栏
>   - 固定 “首页”“购物车”“客服”“加入购物车”“立即购买” 按钮，“购物车” 显示商品数量，“加入购物车”“立即购买” 为核心交易入口，简化下单流程 。
> - 界面功能：
>   - 商品信息展示功能：整合商品图、标题、价格、库存、营销信息，多维度呈现商品价值；通过会员价、优惠活动刺激用户购买欲，评价与店铺信息强化商品可信度，商品详情补充专业内容，降低用户决策成本 ；
>   - 交互与交易功能：支持商品图放大、分享、收藏，满足用户浏览与社交需求；购买配置区灵活调整规格、数量、配送方式，适配不同购物场景；底部操作栏快捷触达交易（加入购物车 / 立即购买 ）、客服咨询、首页 / 购物车切换，提升操作效率 ；
>   - 评价与店铺关联功能：评价模块提供商品口碑参考，引导用户查看完整评价；店铺信息与 “进店逛逛” 按钮，帮助用户延伸浏览店铺其他商品，提升店铺复购与客单价 。
> - 界面操作：
>   - 商品图交互：点击商品图放大查看细节，滑动切换多图；点击播放按钮播放商品介绍 ；
>   - 标签切换：点击 “商品”“评价”“详情” 标签，切换页面内容，“评价” 标签下可点击分类（好评、中评等 ）筛选评价 ；
>   - 购买配置：点击商品数量调整按钮修改购买数量，选择配送方式，自提需确认门店信息；
>   - 交易触发：点击 “加入购物车”，商品进入购物车；点击 “立即购买”，跳转下单页，可直接结算 。
>   - 领券 / 优惠查看：点击 “领券”“优惠” 模块，查看优惠券领取规则、满减活动详情，符合条件可领取优惠券 。
>   - 分享 / 收藏：点击 “分享”，生成商品分享链接 / 海报；点击 “收藏”，商品加入用户收藏列表，可在 “我的收藏” 中查看 。
>   - 评价浏览：点击 “查看全部评价”，进入评价列表页，可查看所有用户评价、撰写评价；评价分类标签点击后，筛选展示对应评价 。
>   - 店铺访问：点击 “进店逛逛”，跳转店铺首页，浏览店铺其他商品、活动。

<a id="d-3-3-5"></a>

#### §3.3.5 商品浏览-商品搜索与筛选界面定义

[查看原 PDF（第 36 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=36)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 筛选与搜索栏：左侧 “商品” 筛选标签可切换为 “店铺” ；中间是输入框，提示文字为 “输入商品名或店铺名” ，用于录入搜索关键词；右侧“搜索” 按钮，点击触发搜索操作 ；
>   - 搜索历史区：展示 “搜索历史” 标题，下方以标签形式呈现用户过往搜索关键词，右侧配垃圾桶图标，用于清空搜索历史 ；
>   - 热门搜索区：呈现 “热门搜索” 标题及红色火焰标识，下方以标签集合形式展示平台推荐的热门搜索词，引导用户发现当下流行搜索内容 。
> - 界面功能：
>   - 搜索范围切换功能：顶部 “商品” 筛选标签，支持切换搜索维度，让用户可按需选择搜索商品或搜索店铺，拓宽搜索场景，提升搜索精准度 ；
>   - 关键词搜索功能：输入框接收用户录入的商品名、店铺名等关键词，结合 “搜索” 按钮，实现商品、店铺的检索，满足用户主动查找特定内容的需求，是平台商品与店铺触达的核心入口之一 ；
>   - 搜索历史管理功能：记录并展示用户搜索历史，方便用户快速回顾、再次访问过往搜索内容；“清空” 图标支持一键清除历史记录，满足用户隐私清理、简化界面的需求 ；
>   - 热门搜索引导功能：聚合平台热门搜索词，基于大数据或运营策略推荐，帮助用户发现潜在需求、了解流行趋势，增加用户搜索行为的多样性，同时为平台推广活动、热门商品引流 。
> - 界面操作
>   - 搜索范围切换操作：点击顶部 “商品” 标签旁的上下箭头，切换搜索范围为“店铺” ，后续搜索将限定在所选范围内；
>   - 搜索操作录入关键词：在输入框输入商品名、店铺名等内容，点击输入框右侧 “搜索” 按钮，或按下键盘回车键，页面跳转至搜索结果页，展示与关键词匹配的商品 / 店铺列表 。
>   - 回顾历史：点击 “搜索历史” 区的标签，快速填充关键词到输入框并触发搜索，重现过往搜索结果 ；
>   - 清空历史：点击搜索历史区右侧垃圾桶图标，搜索历史标签全部清除；
>   - 热门搜索操作：点击热门搜索区的标签，自动填充关键词到输入框并触发搜索，展示对应热门内容的搜索结果，帮助用户快速探索流行商品 /店铺 。

<a id="d-3-3-6"></a>

#### §3.3.6 购物车管理-添加商品界面定义

[查看原 PDF（第 38 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=38)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 商品信息：标题、价格、库存、缩略图；
>   - 配送方式：提供 “快递配送”“同城配送”“门店自提” 三种选项，方便用户按需选择配送渠道；
>   - 数量调整：包含 “数量” 标签，以及减号（-）、数量、加号（+）组成的数量调整控件，支持用户增减购买商品的数量，满足不同购买需求；
>   - 底部设置 “确定” 按钮，引导用户完成加入购物车操作确认。
> - 界面功能：
>   - 商品信息展示功能：通过商品主图、标题、价格、库存、缩略图的组合展示，全方位呈现商品核心信息，让用户在加入购物车环节再次确认商品详情，避免因信息误差导致错误操作，保障购物流程的准确性；
>   - 配送方式选择：提供多样化配送选项，适配不同用户的收货场景，提升用户购物体验的灵活性
>   - 数量调整：支持用户自定义购买数量，满足批量采购、凑单等需求，助力用户优化购物决策 。
>   - 操作确认：“确定” 按钮作为关键操作入口，触发加入购物车的业务逻辑，完成商品加入购物车的流程闭环，推动购物流程向前推进 。
> - 界面操作：
>   - 基础浏览操作：用户进入页面后，可查看商品主图、标题、价格、库存、缩略图等信息，快速确认商品是否为目标购买对象
>   - 配送方式操作：点击 “快递配送”“同城配送”“门店自提” 选项，切换选中状态，系统记录用户选择的配送方式，用于后续购物车管理及下单流程 ；
>   - 数量调整操作：增加数量，点击数量调整控件的加号（+）按钮，数字值递增，每次点击增加 1 个商品数量，最大数量受库存限制 ；减少数量，点击减号（-）按钮，数字值递减，数量最少为 1，点击减号至 1 时，再次点击无变化，避免数量为 0 或负数 ；
>   - 确认加入操作：点击底部 “确定” 按钮，系统执行加入购物车逻辑：校验库存、记录配送方式、数量等信息，将商品添加至用户购物车，添加成功后可跳转回商品详情页，“加入购物车成功～” 。

<a id="d-3-3-7"></a>

#### §3.3.7 购物车管理-编辑商品界面定义

[查看原 PDF（第 40 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=40)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 配送信息栏：显示地址信息，右侧设有 “编辑” 按钮，用于修改收货地址，明确商品配送目的地；
>   - 店铺标识与商品项：以店铺名称作为店铺分组标识，下含具体商品条目，商品左侧有勾选框，用于选择参与结算的商品；商品展示包含缩略图、名称、价格、数量调整控件；
>   - 推荐商品区：呈现推荐商品卡片，包含商品图、名称、价格，拓展用户购物选择；
>   - 全选与总计栏：“全选” 勾选框，用于一键选择 / 取消选择商品列表区所有商品；“总计” ，展示所选商品的总金额，下结算按钮：“去结算” 按钮，显示待结算商品数量，点击触发结算流程；
>   - 导航栏：固定底部导航，含 “首页”“分类”“直播”“购物车”我的”，方便页面跳转。
> - 界面功能：
>   - 配送与商品信息：清晰呈现配送地址、店铺及商品详情（含价格、数量 ），让用户掌握购物车商品的基础信息，确认订单构成 ；
>   - 推荐商品触达：通过 “你可能还喜欢” 模块，基于用户购物车商品或浏览习惯，推荐关联商品，增加商品曝光，促进额外购买 ；
>   - “全选” 状态、商品总计金额直观呈现，帮助用户快速了解购物车选择情况与消费规模 ；
>   - 商品管理：支持勾选商品，决定参与结算的商品范围；数量调整控件可增减商品购买数量；
>   - 地址编辑：“编辑” 按钮关联收货地址修改功能，满足用户变更配送目的地的需求，保障配送准确性 ；
>   - 结算引导：“去结算” 按钮作为购物流程关键节点，点击后跳转至下单结算页面，推动交易闭环 ；
>   - 全局导航：底部导航栏实现页面间快速切换，让用户在购物车、首页、个人中心等模块灵活跳转，完善购物体验路径 。
> - 界面操作：
>   - 基础浏览：用户进入页面，可浏览配送地址、购物车商品列表（含商品信息、数量、价格 ）、推荐商品及底部金额、导航信息，无需交互即可获取购物车整体状态 ；
>   - 单个商品勾选：点击商品左侧勾选框，切换选中 / 未选中状态，选中则参与结算，未选中则排除在本次结算外，同时 “总计” 金额、“去结算” 商品数量动态更新 ；
>   - 全选操作：点击 “全选” 勾选框，一键选择 / 取消选择商品列表区所有商品，批量控制结算商品范围，“总计” 金额和 “去结算” 数量同步变化 ；
>   - 增加数量：点击商品数量调整控件的加号 “+” ，对应商品数量递增，“总计” 金额随数量增加而上升，库存充足时可连续点击，数量受库存限制 ；
>   - 减少数量：点击减号 “-” ，商品数量递减，“总计” 金额同步降低 ；
>   - 地址编辑：点击顶部 “编辑” 按钮，修改收货地址，保存后返回购物车页面，“配送至” 信息更新为修改后内容 ；
>   - 结算操作：点击 “去结算” 按钮，校验所选商品库存、是否满足活动条件后，跳转至结算页面，展示订单确认、支付等流程 ；
>   - 导航操作：点击底部导航栏 “首页”“分类”“直播”“我的” ，分别跳转至对应页面，切换时保存购物车当前状态；点击 “购物车” 可刷新当前页面 。

<a id="d-3-3-8"></a>

#### §3.3.8 购物车管理-删除商品界面定义

[查看原 PDF（第 43 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=43)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 删除确认弹窗，提示“要从购物车移除此商品吗？”；
>   - “取消”按钮放弃删除操作，点击后关闭弹窗；
>   - “确定”按钮执行删除操作，点击后触发商品移除逻辑，购物车商品数量、总计金额等同步更新。
> - 界面功能：
>   - 操作确认：通过弹窗形式，强制用户对 “删除商品” 操作进行二次确认，避免因误触导致商品非预期删除；
> - 界面操作：
>   - 当购物车商品数量通过减号按钮调整至小于 1 时，系统自动触发删除确认弹窗，遮罩覆盖购物车主界面，聚焦用户注意力到弹窗操作；
>   - 点击 “取消” 按钮，弹窗关闭，商品数量恢复为操作前状态；
>   - 点击 “确定” 按钮，从购物车数据中移除对应商品记录，更新购物车商品列表展示；重新计算购物车 “总计” 金额、“去结算” 商品数量；

<a id="d-3-3-9"></a>

#### §3.3.9 购物车管理-结算商品界面定义

[查看原 PDF（第 44 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=44)

> - 界面分析及操作
>   - 界面内容包括：点击“去结算”按钮，触发结算跳转
> - 界面功能：
>   - 商品筛选与聚合：通过勾选商品、全选控制，筛选参与结算的商品，按店铺聚合展示，简化多商品订单的信息管理，清晰呈现订单商品范围；
>   - 总计金额展示选中商品的初步成本，点击“去结算”按钮用户进去订单确认环节；
> - 界面操作：
>   - 点击“去结算”按钮后系统校验商品库存、选中状态，若符合条件则跳转则创建订单页面。

<a id="d-3-3-10"></a>

#### §3.3.10 订单管理-创建订单界面定义

[查看原 PDF（第 45 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=45)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 收货地址，点击右侧箭头可新增或编辑地址
>   - 店铺及商品信息：店铺名称、商品图、价格、购买数量
>   - 配送服务：用户选择的配送类型
>   - 配送费用：如有展示配送费用
>   - 店铺优惠：可选择店铺优惠券
>   - 订单备注：用户备注信息
>   - 开具发票：若选择需要开具发票则需填写发票信息
>   - 平台优惠：若有平台优惠券则可选择
>   - 积分抵扣：若有可用积分可选择抵扣金额
>   - 商品总价：展示商品总价
>   - 应付运费：展示所需运费
> - 界面功能：
>   - 收货信息呈现：清晰展示收货地址、联系人及电话，让用户确认配送信息的准确性，保障商品能准确送达 ；
>   - 商品与费用明细：完整呈现商品信息、各项费用（配送费、商品总价等 ）、优惠及积分抵扣情况，使用户对订单成本构成一目了然，提升消费透明度；
>   - “提交订单” 按钮作为核心操作，触发订单创建及后续支付流程。
> - 界面操作：
>   - 地址编辑：点击收货信息区右侧箭头图标，跳转至地址管理页面，可进行新增地址、选择已有地址、修改当前地址等操作，保存后返回创建订单页面，收货信息同步更新；
>   - 店铺优惠查看：查看可参与的优惠内容，若有可适用优惠，返回后系统自动计算优惠金额并更新订单合计；
>   - 订单备注填写：点击 “订单备注” 区域，弹出输入框，用户可填写如 “优先发货”“包装需求” 等留言内容，确认后保存到订单信息中；
>   - 发票设置调整：点击 “开具发票” 区域，进入发票设置页面，可选择开具发票或变更为开具发票状态，保存后订单页同步更新发票信息 。
>   - 平台优惠：点击 “平台优惠” 区域，查看平台当前可使用的优惠活动，若有可适用优惠，按规则勾选后系统更新订单合计金额
>   - 积分抵扣选择：点击 “积分抵扣” 的单选框，若用户有可用积分，可选择使用积分抵扣部分金额，订单合计金额同步调整 。
>   - 订单提交操作：点击 “提交订单” 按钮，系统执行以下操作：校验订单信息完整性；若校验通过，生成正式订单，锁定商品库存，跳转至支付页面；若校验不通过，弹出提示信息，引导用户修正订单信息后重新提交 。

<a id="d-3-4-4"></a>

#### §3.4.4 商品管理-属性管理界面定义

[查看原 PDF（第 61 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=61)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 数据搜索：属性名称、查询按钮、清空按钮
>   - 操作按钮：新建
>   - 数据列表：属性名称、属性值、操作列（编辑、删除）
> - 界面功能：属性搜索、属性列表展示、属性新增、属性编辑、属性删除
> - 界面操作：输入搜索条件搜索、点击查询按钮筛选符合条件的属性列表、点击清空按钮重置搜索条件、属性新增、属性编辑、属性删除

<a id="d-3-4-5"></a>

#### §3.4.5 商品管理-分类管理界面定义

[查看原 PDF（第 62 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=62)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 操作按钮：新建
>   - 数据展示：通过树形数据转换处理分类数据，按层级展示一级、二级、三级等多级分类，每个分类项展示：分类名称、状态、操作（编辑、上架/下架、删除）
> - 界面功能：分类数据展示、分类管理（新增、编辑、删除）、状态切换（上架/下架）、分类选择与层级切换
> - 界面操作：分类数据展示、分类管理（新增、编辑、删除）、状态切换（上架/下架）、分类选择与层级切换

<a id="d-3-4-6"></a>

#### §3.4.6 商品管理-商品列表界面定义

[查看原 PDF（第 63 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=63)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 数据筛选：商品编码、商品名称、商品分类、累计销量、当前价、查询按钮
>   - 操作按钮：状态切换（全部、在售中、已售空、已下架、）发布按钮
>   - 数据展示：选择列、商品信息、商品名称、当前价/市场价、累计销量、库存、序号、商品状态、操作（编辑、上架/下架、删除）
> - 界面功能：商品筛选与搜索功能、商品数据展示功能、商品管理功能（编辑、上架/下架、删除）
> - 界面操作：商品筛选与搜索功能、商品数据展示功能、商品管理功能（编辑、上架/下架、删除）、发布商品

<a id="d-3-4-7"></a>

#### §3.4.7 商品管理-发布商品界面定义

[查看原 PDF（第 64 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=64)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 商品基本信息：平台分类、店铺分类、商品标题、商品卖点、所属品牌、基本属性、商品排序、商品主图、商品轮播图
>   - 商品销售信息：销售属性、价格及库存、总库存
>   - 商品详情：详情内容配置
>   - 操作按钮：立即发布、重置
> - 界面功能：基础信息配置、销售属性与库存配置、商品详情配置、表单校验与提交、重置表单功能
> - 界面操作：基础信息配置、销售属性与库存配置、商品详情配置、表单校验与提交、重置表单操作

<a id="d-3-5-5"></a>

#### §3.5.5 商品管理-属性管理界面定义

[查看原 PDF（第 73 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=73)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 数据搜索：属性名称、查询按钮、
>   - 操作按钮：新增按钮
>   - 数据列表：创建时间、更新时间、属性名称、搜索类型、属性类型、操作列（编辑、删除）
> - 界面功能：属性搜索、属性列表展示、属性新增、属性编辑、属性删除
> - 界面操作：输入搜索条件搜索、点击查询按钮筛选符合条件的属性列表、属性新增、属性编辑、属性删除

<a id="d-3-5-6"></a>

#### §3.5.6 商品管理-品牌管理界面定义

[查看原 PDF（第 74 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=74)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 数据操作：创建按钮
>   - 数据展示：创建时间、更新时间、品牌名称、品牌描述、品牌 logo、检索首字母、排序、状态、操作列（编辑、上架/下架、删除）
> - 界面功能：品牌数据列表展示、品牌新增、品牌编辑、品牌删除、状态切换（上架/下架）
> - 界面操作：品牌数据列表展示、品牌新增、品牌编辑、品牌删除、状态切换（上架/下架）

<a id="d-3-5-7"></a>

#### §3.5.7 商品管理-分类管理界面定义

[查看原 PDF（第 75 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=75)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 操作按钮：创建
>   - 数据展示：通过树形数据转换处理分类数据，按层级展示一级、二级、三级等多级分类，每个分类项展示：分类名称、状态、操作（编辑、上架/下架、删除）
> - 界面功能：分类数据展示、分类管理（新增、编辑、删除）、状态切换（上架/下架）、分类选择与层级切换
> - 界面操作：分类数据展示、分类管理（新增、编辑、删除）、状态切换（上架/下架）、分类选择与层级切换

<a id="d-3-5-8"></a>

#### §3.5.8 商品管理-列表管理界面定义

[查看原 PDF（第 76 页起，插图见原页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=76)

> ##### 界面分析及操作
>
> - 界面内容包括：
>   - 数据筛选：商品编码、商品名称、商品分类、累计销量、当前价、查询按钮
>   - 操作按钮：状态切换（全部、在售中、已售空、已下架、）发布按钮
>   - 数据展示：选择列、商品信息、商品名称、当前价/市场价、累计销量、库存、序号、商品状态、操作（编辑、上架/下架、删除）
> - 界面功能：商品筛选与搜索功能、商品数据展示功能、商品管理功能（编辑、上架/下架、删除）
> - 界面操作：商品筛选与搜索功能、商品数据展示功能、商品管理功能（编辑、上架/下架、删除）、发布商品
