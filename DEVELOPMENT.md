# 淘贝开发与贡献指南

[返回项目首页](README.md)。本文面向要在本机运行、测试或修改淘贝的贡献者。若 PR 改变了启动步骤、接口路径或构建产物，请在同一次 PR 中更新相应示例，并重新验证。

[第一次构建与启动](#start) · [项目结构与服务分工](#layout) · [技术栈](#stack) · [验证与排错](#check) · [如何贡献](#contribute)

<a id="start"></a>

## 第一次构建与启动：先跑一个商品服务

**目标：** 从一份刚克隆的代码出发，在自己的电脑上看到商品服务返回 `{"status":"UP"}`。只需要 Git 和 **JDK 17 或 21**；IDEA 可选。这个例子不需要单独安装 Maven、Docker、MySQL 或 Nacos。

### 1. 获取代码并检查环境

以下示例使用 Windows PowerShell。每段上方都注明从哪个目录执行。第一次下载 Maven 和项目依赖需要联网。

~~~powershell
git --version
java -version
javac -version
git clone https://github.com/Muyunaaaa/nwpu_taobay.git
cd nwpu_taobay
~~~

已经有仓库就跳过克隆，打开现有目录。如果能运行 java 却不能运行 javac，先确认安装的是 **JDK** 而不是只有运行环境。从现在开始，“仓库根目录”指能同时看到 backend、docs 和 deploy 的这一层。准备贡献但没有写权限的同学，克隆前先看[贡献指南](#contribute)中的 Fork 说明。

### 2. 构建：把源码变成可运行的文件

从**仓库根目录**执行：

~~~powershell
cd backend
.mvnw.cmd -version
.mvnw.cmd -pl services/product -am package
~~~

第一条 Maven 命令会显示实际使用的 Maven 和 Java 版本。第二条中，`-pl services/product` 表示选中商品模块，`-am` 表示连同它需要的本仓库模块一起构建，`package` 会编译、运行测试并打包。看到 **BUILD SUCCESS** 后，应能在 `services/product/target/` 找到可执行文件 `product-service-0.0.1-SNAPSHOT.jar`。**构建成功并不会自动启动服务。** macOS/Linux 把示例中的 `.mvnw.cmd` 换成 `sh ./mvnw` 即可。

### 3. 启动并验证

保持在 **backend 目录**，启动刚刚打出的包：

~~~powershell
java -jar services/product/target/product-service-0.0.1-SNAPSHOT.jar
~~~

看到日志中的 `Started ProductApplication` 后，保持这个窗口开着。在浏览器打开 <http://localhost:9114/actuator/health>，或在**另一个终端**执行：

~~~powershell
curl.exe -i http://localhost:9114/actuator/health
~~~

期望看到 **HTTP 200** 和包含 `"status":"UP"` 的响应。macOS/Linux 使用 `curl`。回到启动服务的窗口按 **Ctrl+C** 即可停止。只改了商品服务时，重新构建并启动它就行，不必重启其他服务。

### 用 IDEA 开发，不必每改一行就手动打包

1. 用 **File → Open** 打开仓库根目录。找到 [backend/pom.xml](backend/pom.xml)，若 IDEA 没有自动导入，右键选择 **Add as Maven Project**，或在 Maven 窗口链接这个文件。
2. 在 **Project Structure → Project SDK** 选择 JDK 17 或 21，并让 Maven Runner 使用同一个 JDK。打开右侧 Maven 窗口并重新加载项目。
3. 打开 [ProductApplication.java](backend/services/product/src/main/java/com/nwpu/taobay/product/ProductApplication.java)，点击 main 方法旁边的运行按钮。父工程没有 main 方法，不需要运行。
4. 访问上面同一个健康地址；用 IDEA 的停止按钮结束。**IDEA 启动与 JAR 启动任选一种**，同时运行会争用 9114 端口。

<a id="layout"></a>
## 项目结构：一次请求会经过哪里？

~~~text
nwpu_taobay/
├── backend/
│   ├── pom.xml               父工程：统一版本、列出参与构建的模块，自身不运行
│   ├── mvnw、mvnw.cmd、.mvn/   Maven 启动脚本和版本配置，所有模块共用一套
│   ├── gateway/              统一 HTTP 入口，按路径转给对应业务服务
│   └── services/             10 个业务服务，各有自己的 JAR、配置、测试和 Dockerfile
├── docs/                     原始需求、概要设计、架构图片和需求归属表
├── deploy/                   Compose 配置：把已打包的服务放入容器，连接起来
├── tests/                    项目级验收说明；可执行的模块测试在各自 src/test 下
└── README.md                 项目首页
~~~

**例子：购物车不是订单。** 按设计，消费者搜索商品时，请求经 gateway 到 search；点开商品、加购、修改数量时，由 product 处理。点“确认订单”后才进入 order。付款和支付渠道通知由 payment 负责，订单状态仍由 order 管理。网关只负责把请求送到正确的服务，不计算价格，也不修改订单。这是**待实现的业务流程**；当前网关已能转发，目标服务没有实现的业务路径仍会返回 404。

| 模块（点击查看说明） | 默认端口 | 它负责什么 | 容易分错的地方 |
|---|---:|---|---|
| [gateway](backend/gateway/README.md) | 8080 | 按 /mall4cloud_服务名/… 原样转发 | 网关自身健康不表示下游全部可用；本地配置不提供生产鉴权 |
| [product](backend/services/product/README.md) | 9114 | 商品详情、规格、分类、品牌、库存、购物车 | 改购物车数量在这里，不在 order |
| [search](backend/services/search/README.md) | 9108 | 消费者和管理端检索商品、筛选列表 | 负责查，不负责发布或改价 |
| [order](backend/services/order/README.md) | 9106 | 确认、提交、查询、取消订单及确认收货 | 接收订单操作，不直接处理支付渠道通知 |
| [payment](backend/services/payment/README.md) | 9113 | 发起支付、查询支付结果、接收回调 | 支付结果和订单业务状态是两件事 |
| [user](backend/services/user/README.md) | 9105 | 消费者注册、个人资料、地区和收货地址 | 注册归 user，登录归 auth |
| [auth](backend/services/auth/README.md) | 9101 | 登录、退出、验证码和令牌刷新 | 验证“你是谁”，不配置角色菜单 |
| [rbac](backend/services/rbac/README.md) | 9102 | 角色、菜单、按钮等权限 | 定义“允许做什么”，不维护店员档案 |
| [multishop](backend/services/multishop/README.md) | 9103 | 入驻、店铺、店员、热搜和轮播图 | 配置热搜词与执行商品搜索不是同一件事 |
| [platform](backend/services/platform/README.md) | 9112 | 平台管理员账号和系统配置 | 管理员操作品牌或店铺仍找 product 或 multishop |
| [biz](backend/services/biz/README.md) | 9000 | 公共文件上传、素材和分组 | 保存图片文件；哪个商品使用图片由 product 决定 |

**怎么看设计文档？** 先从[需求规格说明书](docs/网上商城系统--软件需求规格说明书.pdf)找到使用者和场景，再从[概要设计说明书](docs/网上商城系统--概要设计说明书.pdf)查接口表，最后对照[需求与服务归属表](docs/service-map.md)选模块。退款、积分、评价、发货等仍有待补充的接口，不要把建议归属当成已实现接口。

<a id="stack"></a>
## 技术栈：现在用到了什么？

| 状态 | 技术 | 在淘贝中的用途 |
|---|---|---|
| 已使用 | Java、Spring Boot 3.5.16、Spring Web、Actuator | 启动独立的 HTTP 服务，提供健康检查 |
| 已使用 | Spring Cloud 2025.0.3、Gateway Server Web MVC | 网关按固定路径和目标地址转发请求 |
| 已使用 | Maven Wrapper（Maven 3.9.11）、JUnit 5、Spring Boot Test | 统一构建命令、运行自动化测试、生成 JAR |
| 可选 | Docker、Docker Compose | 用同一套配置在本机启动多个应用容器 |
| 设计目标，未接入 | Vue.js、MySQL、Redis | 三端页面、业务数据持久化和缓存 |
| 设计目标，未接入 | Nacos、Seata、RocketMQ | 服务注册与配置、跨服务事务、异步消息 |
| 设计目标，未接入 | Elasticsearch、MinIO | 商品搜索索引、图片等对象存储 |

依赖版本以父 POM、网关 POM 和 Wrapper 配置为准。首次开发不用先把表中所有软件装一遍。

<a id="check"></a>
## 怎么验证改动真的有效？

在 **backend 目录**按改动范围选择命令。自动化测试自行启动随机端口，不需要预先用 IDEA 启动商品服务。

| 想确认什么 | Windows 命令 | 通过标准 |
|---|---|---|
| 我改的商品模块没有破坏原有测试 | `.mvnw.cmd -pl services/product -am test` | 测试报告没有失败或错误，最后 BUILD SUCCESS |
| 网关实际转发了请求，而不仅仅是启动成功 | `.mvnw.cmd -pl gateway -am test` | 商品路由测试验证模拟下游收到原始路径和查询参数 |
| 全仓库后端能测试并交付 | `.mvnw.cmd package` | 构建摘要中各模块成功，每个应用自己的 target 下有 JAR |

**手动验收新接口：** 除了看控制台，还要实际发送请求，核对 HTTP 状态码、返回字段以及数据变化。比如修改购物车数量，至少验证合法数量修改成功、非法数量没有改变原值；具体错误码以本次约定的接口为准。健康检查不能替代业务测试。每个模块的测试明细在自己的 `target/surefire-reports/`。更多验收场景见[测试说明](tests/README.md)。

**可选：用 Docker 验证交付方式。** 先启动 Docker 引擎，再从**仓库根目录**执行以下步骤。当前 Dockerfile 使用本机打好的 JAR，不会替你编译 Java。

~~~powershell
cd backend
.mvnw.cmd package
cd ../deploy
docker compose config -q
docker compose up --build -d product gateway
docker compose ps
curl.exe -i http://localhost:9114/actuator/health
curl.exe -i http://localhost:8080/actuator/health
docker compose down
~~~

`config -q` 成功一般没有输出，只说明配置可解析；`ps` 查看容器是否运行，两个 HTTP 请求分别验证商品服务和网关本身。最后一条停止本地容器。不要与占用同一端口的 IDEA 进程同时启动。独立更新单个容器见[部署说明](deploy/README.md)。

| 你看到的现象 | 先检查什么 |
|---|---|
| 找不到 mvnw.cmd 或提示没有 POM | 看终端当前目录；从仓库根目录进入 backend，Windows 命令前保留 .\ |
| Java 版本错误，或提示找不到编译器 | 比较 java -version、javac -version、Wrapper 的 -version 输出；确认 JAVA_HOME 和 IDEA 指向 JDK 17 或 21 |
| 第一次构建卡在下载或依赖解析失败 | 查看第一个下载错误，检查网络、代理或 Maven 镜像；不必为此修改业务代码 |
| 9114 端口已被占用 | 停掉自己先前启动的商品服务或容器；也可给新进程设置 SERVER_PORT，访问时同步改端口 |
| 浏览器连接失败或返回 404 | 连接失败先看启动日志和端口；能访问健康检查但业务路径 404，检查路径和该接口是否已经实现 |
| 单测失败，但不知道从哪里看起 | 找 Maven 输出中的第一个失败模块与测试名，打开该模块的测试报告；修复后先跑该模块，再跑全量 |

<a id="contribute"></a>
## 如何贡献：从领取需求到第一个 PR

### 1. 选一件小事，确定“做到什么算完成”

先查看已有 Issue、PR 或团队分工，避免和别人同时做同一件事。可以贡献业务代码、测试、复现步骤或文档。以“修改购物车商品数量”为例：先记下需求 **3.3.7**，查到接口族 **/mall4cloud_product/a/shop_cart/**，因此改 product，而不是看到“结算”就改 order。开始前和协作者确认请求字段、响应、权限和异常行为；文档未定的地方先讨论。

### 2. 从团队约定的基线创建分支

**有原仓库写权限：** 克隆原仓库后，从仓库根目录执行下列命令。示例以 master 为目标分支；若某次任务约定从开发分支开始，建分支和发 PR 时都改用那个分支。已有未提交改动时先运行 git status，看清归属，不要为了切分支丢弃工作。

~~~powershell
git fetch origin
git switch -c feat/product-cart-quantity origin/master
~~~

**没有写权限：** 在 GitHub 上先 Fork 到自己的账号，克隆自己的 Fork。此时 origin 是你自己的仓库；添加一次 upstream 指向原仓库，再从原仓库基线创建分支：

~~~powershell
git remote add upstream https://github.com/Muyunaaaa/nwpu_taobay.git
git fetch upstream
git switch -c feat/product-cart-quantity upstream/master
~~~

分支名描述这次改动即可，例如 `feat/product-cart-quantity`（功能）、`fix/payment-status`（修复）、`docs/local-build`（说明）。不要直接往 master 上开发。

### 3. 在正确的位置写代码和测试

| 商品服务内的位置 | 新贡献者应该怎样使用 |
|---|---|
| src/main/java/com/nwpu/taobay/product/ | Java 业务代码。比如在根包下创建 cart 子包，把请求入口和购物车规则放在这里，避免所有代码塞进启动类 |
| src/main/resources/application.yml | 端口、应用名等配置。不要写真实密码、Token 或私人机器路径 |
| src/test/java/com/nwpu/taobay/product/ | 给改动配测试。先写一个能暴露问题的用例，再修复它；已有健康检查不是购物车规则的测试 |
| README.md | 写明实现了什么、怎样调用、预期结果、错误示例和验证命令；区分实现和计划 |

对这个例子，接口入口负责接收参数，业务逻辑负责判断“这条记录是否属于当前用户、数量是否合法”。至少覆盖一次成功、一次非法数量、一次试图修改别人的购物车。不要让 product 直接修改订单数据。确实要改服务间约定时，在同一个 PR 说明提供方、调用方和兼容性，并更新[服务归属表](docs/service-map.md)。

### 4. 本地检查后再提交

先用上面的命令跑所改模块测试；改了公共构建、网关或跨模块接口，再执行全量 package。然后回到**仓库根目录**，检查你要交给评审者的内容：

~~~powershell
git status --short
git diff
git add -- backend/services/product/src backend/services/product/README.md
git diff --cached
git commit -m "feat(product): 支持修改购物车商品数量"
git push -u origin feat/product-cart-quantity
~~~

上面是购物车任务的示例；贡献文档就只添加实际修改的文档。如果同目录还有不相关的工作，用 `git add -p` 逐段选择。**git diff --cached 显示的才是即将提交的内容**。不要提交 target、个人 IDEA 设置、日志或密钥。第一次执行 commit 若被提示身份未配置，可在仓库内用 `git config user.name "你的名字"` 和 `git config user.email "你的提交邮箱"` 设置后重试。

### 5. 发 Pull Request，交给别人复核

在 GitHub 打开 **Compare & pull request**。Base 选原仓库的目标分支（通常是 master），Compare 选刚推送的功能分支；Fork 方式要确认 Compare 来自自己的账号。PR 是请团队检查并合并这次改动，不是让你再上传一份文件。

可以直接用以下提纲写 PR 描述：

~~~text
需求 / Issue：哪条需求？修复什么现象？
改动范围：哪些服务、接口或文档变了？有无兼容性影响？
验证方法：从哪个目录执行了什么命令？测试结果是什么？
复核步骤：给一个输入和预期输出，让另一位同学可以照做。
未完成事项：哪些条件没测，哪些功能不在本次范围？
~~~

收到意见后，在**同一分支**修改、测试、commit，再执行 git push；原 PR 会自动更新，不需要重新开 PR。纯文档贡献也要验证：用 GitHub 预览检查排版和相对链接，实际试过的命令写“已验证”，没试过的不要写成通过。
