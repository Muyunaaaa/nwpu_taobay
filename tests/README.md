# 测试与验收

**简体中文** | [English](README.en.md)

## 目录与执行范围

以下命令从仓库根目录运行。开发、部署辅助脚本见 [scripts](../scripts/README.md)。

| 位置 | 类型 | 依赖与执行方式 |
|---|---|---|
| `backend/services/<服务>/src/test/java/` | 各服务的 Java 自动化测试 | Maven；auth/user 的数据库及验证码测试需要 Docker |
| `backend/gateway/src/test/java/` | 网关健康与转发测试 | Maven |
| `tests/scripts/registration/` | 注册环境脚本回归 | PowerShell 5.1/7；Docker 替身，无网络、密钥或短信 |
| `tests/integration/merchant/` | 商家登录真实服务验收 | Python 3；带专用测试标签的隔离商家登录栈 |
| `tests/integration/registration/` | 真实基础设施验收 | Python 3；已启动的 MySQL、Redis、Leaf、auth、user、biz |
| `tests/manual/registration/` | 真实手机短信注册验收 | 人工确认发送、输入手机验证码；可能计费，不进入自动 CI |

Java 测试保留 Maven 标准目录及原有 package，避免破坏测试发现和包内访问。按服务组织，健康检查、账号持久化、验证码、注册与短信适配测试以类名区分。

## 脚本回归

运行 `powershell.exe -NoProfile -File tests/scripts/registration/live-sms-stack.Tests.ps1` 可验证 15 个本地端点、Docker 警告兼容、环境恢复及无凭据停止场景。测试调用真实入口脚本，但在临时目录中用 Docker 替身运行；不会访问本机容器或短信配置。与镜像测试一起兼容 Windows PowerShell 5.1 / PowerShell 7。

本地短信启动脚本的镜像缓存、主源失败切换、双源失败、标记失败与强制刷新，可用 `powershell.exe -NoProfile -File tests/scripts/registration/live-sms-images.Tests.ps1` 检查（PowerShell 7 也可执行）。六个场景通过替身模拟 Docker，不访问网络、不读取云凭据、不发送短信。真实环境准备检查用 `scripts/registration/live-sms-stack.ps1 prepare`；首次运行步骤见[短信联调](../deploy/live-sms.md)。

## Java 测试与 CI

[Backend CI](../.github/workflows/backend-ci.yml) 在每个 PR 和每次推送到 master 时运行。**Backend verification** 使用 JDK 17 全量构建和测试后端，再用生成的 JAR 构建商品、网关两个容器并检查 HTTP 健康状态。**Script verification** 在 Windows PowerShell 5.1 和 PowerShell 7 中运行脚本回归。网关路径转发由 Maven 测试验证。这不发布镜像，也不会部署线上商城。

`user` 和 `auth` 的数据库测试通过 Testcontainers 各自启动临时 MySQL 8.4。先启动 Docker，再从仓库根目录运行 `.\backend\mvnw.cmd -f backend/pom.xml -pl "services/user,services/auth" -am test`。无需启动 Compose 或加载 `deploy/.env`；首次运行需要下载测试镜像。数据库随测试进程清理。

## 基础设施集成验收

注册依赖覆盖配置也由同一检查构建和启动：真实 MySQL、Redis、Leaf、auth、user、biz。`registration-infrastructure.py` 并发获取 2500 个 Leaf ID，覆盖多个号段，重启后再取 2500 个并检查未重用 ID；CI 还检查 Redis AOF 重启保留标记、内部接口鉴权，以及未配置短信供应商时明确返回 503。该检查不替换生产短信发送器，也不声称已经验证真实短信注册成功。

在隔离的注册测试栈中，可设置 `REGISTRATION_SERVICE_TOKEN` 后执行 `python3 tests/integration/registration/registration-infrastructure.py --state-file <临时路径>`；重启 Leaf 后，用同一路径增加 `--after-restart` 再执行。端口不同时用 `--leaf-url`、`--auth-url`、`--user-url`、`--biz-url` 指定地址。部署及已有数据库初始化步骤见[部署说明](../deploy/README.md)。

## 真实短信人工验收

按[联调手册](../deploy/live-sms.md)启动注册环境后，执行 `./tests/manual/registration/test-live-registration.ps1`。该脚本会提示确认一次可能计费的发送，再要求输入手机收到的验证码。已有 Taobay 发出的有效码时增加 `-SkipSend`，只继续注册。不要将此人工验收脚本加入自动 CI。

## 商家登录集成验收

`tests/integration/merchant/merchant-login.py` 连接真实 auth、multishop、MySQL、Redis 和网关，按设计 §3.4.1 验证“密码校验 → 滑块 → 登录”。覆盖两阶段票据不可用作会话、真实图片与滑块校验、票据重放、刷新退出、审计、五次失败锁定、账号禁用及凭据版本实时失效，并验证商家令牌不能读取会员资料。

该脚本只允许明确标记的隔离测试栈：Compose 项目名须为 `taobay-ci-*` 或 `taobay-test-*`，mysql、redis、auth、gateway 四个容器均须有 `io.taobay.integration-test=true` 标签以及匹配的 Compose project/service 标签。HTTP 地址必须对应所选容器的本机发布端口；Podman host 网络则必须显式设置 `SERVER_ADDRESS=127.0.0.1` 和匹配的 `SERVER_PORT`。脚本在任何数据操作前校验这些条件。它通过隔离 Redis 内的私有生成数据构造成功轨迹，不新增应用绕过入口、不输出答案或令牌；使用随机员工及店铺标识，结束时仅删除自己创建的行和缓存键。不要向共享开发库添加这些测试标签。

使用 `compose.yaml`、`compose.registration.yaml`、`compose.multishop.yaml` 和仅供测试的标签/独立数据卷覆盖文件启动后执行：

```sh
python3 tests/integration/merchant/merchant-login.py \
  --project taobay-test-example \
  --mysql-container <mysql容器> --redis-container <redis容器> \
  --auth-container <auth容器> --gateway-container <gateway容器>
```

Podman 增加 `--engine podman`；自定义端口用 `--auth-url`、`--gateway-url`，Redis 容器内监听端口用 `--redis-port`。CI 自动生成专用项目、数据卷及临时密码，执行该脚本后销毁专用卷。此验收无需短信供应商，不发送短信或支付请求。

## 平台商品目录验证

准备 Docker 兼容运行时后，从仓库根目录运行 `sh backend/mvnw -f backend/pom.xml -pl services/product -am test`（Windows 使用 `backend\mvnw.cmd`）。`PlatformProductAttributeTests`、`ProductBrandTests`、`ProductPlatformCategoryTests` 覆盖数据库校验、全局分类引用、三级限制、跨店铺下架及事务审计；`ProductPlatformAccessTests`、`ProductPlatformCatalogHttpTests` 使用隔离上游 fixture 检查独立平台授权、显式分域和 HTTP 契约。这些 fixture 不替代真实 platform→RBAC→auth 联调。验证结果记录在对应 PR 与 CI 中。

## 商家商品录入验证

准备 Docker 兼容运行时后，运行 `sh backend/mvnw -f backend/pom.xml -pl services/product -am test`（Windows 使用 `backend\mvnw.cmd`）。录入测试保留在既有商品测试目录：`ProductPublicationMigrationTests` 检查旧数据迁移兼容，`ProductPublicationIdsTests` 检查 Leaf 发号契约，`ProductPublicationReferenceTests` 检查商品引用及目录删除保护。`ProductPublicationTests` 综合覆盖精确金额与公开详情兼容、属性/分类/品牌校验、SKU 组合和身份保留、库存不得减少、下架商品编辑不重上架、事务审计回滚、HTTP 权限/归属/严格解析、旧商品缺快照时拒绝管理操作，以及分类下架与录入并发串行化。录入变更应执行完整商品模块测试集。使用专用测试库和隔离上游 fixture，勿向共享开发数据填入样例商品。测试与接口回读不代表前端、搜索或交易主线整体验收，执行结果记录在对应 PR/CI。

## 商家商品快捷编辑验证

准备 Docker 兼容运行时后，执行 `sh backend/mvnw -f backend/pom.xml -pl services/product -am test`（Windows 使用 `backend\mvnw.cmd`）。`ProductQuickEditTests` 验证仅修改提交字段、SKU 身份及上/下架状态保持、精确元转分、库存不得减少及总库存重算、跨店铺/SKU 归属、旧数据显式迁移边界、严格 HTTP 解析与精确权限、审计失败原子回滚，以及等待目录锁后按最新已提交库存校验。`ProductQuickEditAvailabilityTests` 检查数据库/事务故障返回 503、无连接信息泄露并保留不缓存响应。使用隔离数据库及上游 fixture，执行结果记录在 PR/CI；不代表搜索、违规重上架审批、前端或订单支付已验收。提交前仍须按贡献指南执行完整后端 `verify`。

## 商品删除验证

`ProductRouteTests` 通过真实网关与本地 HTTP fixture 检查固定长度/流式 DELETE 表单正文及查询串分别转发，防止正文被改写成查询参数；可运行 `sh backend/mvnw -f backend/pom.xml -pl gateway -am test`。

准备 Docker 兼容运行时后，执行 `sh backend/mvnw -f backend/pom.xml -pl services/product -am test`（Windows 使用 `backend\mvnw.cmd`）。`ProductDeletionTests` 使用隔离 MySQL 与上游 fixture 检查商家/平台精确权限与身份分域、先鉴权再严格解析（含表单/流式正文及无效媒体类型）、跨店归属、平台删除无归属旧商品、已归属旧商品删除、多 SKU/属性引用清理及审计、重复删除 404、真实外键冲突和审计失败的整体回滚、等待目录/店铺锁后重新读取 SKU，以及购物车快照与 ADD 记录保留和失效报价。`ProductDeletionAvailabilityTests` 检查数据库/事务故障统一 503、不泄露连接细节并保留不缓存响应。测试不向共享开发库写入样例数据；运行结果记录在 PR/CI，提交前仍须执行完整后端 `verify`。这些检查不代表上下架审批、搜索、前端或订单支付已验收。

## 商品上下架与违规审核验证

准备 Docker 兼容运行时后，执行 `sh backend/mvnw -f backend/pom.xml -pl services/product -am test`（Windows 使用 `backend\\mvnw.cmd`）。`ProductLifecycleTests` 使用隔离 MySQL 与上游 fixture 检查普通上下架、平台违规下架、原因私有、禁止绕过审批、申请/批准/拒绝/保存后再申请、同一决定重试与旧申请冲突、待审完整/快捷编辑使申请过期、分类/祖先/品牌/属性与 SKU 校验、分类级联保留审核元数据及不自动恢复、旧数据归属边界、公开详情/购物车状态、精确双域权限及严格原始请求处理、真实审计约束失败回滚、锁等待后重读版本与申请，以及无新增 Leaf 调用。`ProductLifecycleMigrationTests` 检查 V12→V13 旧数据默认值及数据库审核约束；`ProductLifecycleAvailabilityTests` 检查数据库/事务故障 503、不泄露连接细节及不缓存响应。测试使用专用数据，不写共享开发库；执行结果记录在 PR/CI。提交前仍执行完整后端 `verify`；不代表搜索、聚合价格、前端或订单支付已验收。

## SKU 库存锁定验证

先启动 Docker Desktop。在 IDE 测试视图中运行 product 的 `SkuStockLockTests`、`SkuStockLockMigrationTests`、`ProductPublicationTests` 和 gateway 的 `ProductRouteTests`。若容器内存有限，可以在测试运行配置的虚拟机选项中设置 `-Dspring.test.context.cache.maxSize=2`，减少同时保留的临时数据库数量。

检查 V13 升级、可售量与实物库存、跨店整单回滚、并发抢购最后一件、付款与取消互斥、重复调用、过期回收、商品修改与删除、购物车失效、会员隔离及网关移除内部请求头。测试使用临时 MySQL 和模拟的上游身份，不需要真实订单密钥。真实订单与支付联调需待对应服务实现。

## 会员购物车验证

准备 Docker 兼容运行时后，执行 `sh backend/mvnw -f backend/pom.xml -pl services/product -am test`（Windows 使用 `backend\mvnw.cmd`）。`ProductMemberAccessTests`、`ProductMemberAuthorizationContractTests` 使用隔离 fixture 检查既有本人资料接口契约、会员身份域/账号状态边界与依赖错误处理。`ProductCartMigrationTests` 检查 V12 持久化及商品删除后保留快照的迁移边界。`MemberShoppingCartTests` 覆盖购物车领域行为，包括持久化合并、数量/选中修改、归属安全的批量操作、ADD 重放、SKU 删除后的失效快照、旧元价格精确转换及选中原价汇总。`MemberShoppingCartAvailabilityTests` 检查数据库及事务基础设施故障统一返回 503，且不泄露连接细节。使用隔离数据库和依赖，不替代完整订单/支付验收；执行结果记录在 PR/CI。
