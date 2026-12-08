# 淘贝开发与贡献指南

**简体中文** | [English](DEVELOPMENT.en.md)

[返回项目首页](README.md)。

本文面向第一次接触项目的开发者。按照从前到后的顺序依次执行即可

<a id="start"></a>

## 如何验证环境？

### 对于Windows

powershell中执行：

```bash
git --version
java -version
javac -version
```

要求jdk17以上，最好为jdk21

#### 安装docker desktop

如果使用windows系统，需要下载docker desktop

启动 Docker Desktop 后，输入 `docker version` 查看 Client 和 Server 信息，再用 `docker compose version` 检查 Compose。

> https://github.com/microsoft/WSL/releases

### 对于Linux

省略，直接下载对应的包即可

## 如何克隆项目？

在目录下：

```bash
git clone https://github.com/Muyunaaaa/nwpu_taobay.git
cd nwpu_taobay
```

## 项目的每个部分是干什么的？

```apl
nwpu_taobay/
├── backend/
│   ├── pom.xml               父工程：统一版本、列出参与构建的模块，自身不运行
│   ├── mvnw、mvnw.cmd、.mvn/   Maven 启动脚本和版本配置，所有模块共用一套
│   ├── gateway/              统一 HTTP 入口，按路径转给对应业务服务
│   └── services/             10 个业务服务，各自为spring boot应用，相互独立，微服务架构
├── docs/                     原始需求、概要设计、架构图片和需求归属表
├── deploy/                   Compose 配置：把已打包的服务放入容器，连接起来，用于统一启动服务
├── tests/                    项目级验收说明；可执行的模块测试在各自 src/test 下
└── README.md                 项目首页
```

## 一上手应该做什么？

1. 使用IDEA打开项目

2. 创建并初始化整个项目的环境变量文件.env，存放在deploy文件夹中，并将环境变量共享到后端子服务中

   会给每个数据库随机初始化一个密码，后续可以在.env中修改，但需要满足相同位数无特殊字符

   该环境变量为整个项目的环境变量，所有前后端服务及其子服务共享

   具体方法为：

   - 方法一（仅限IDEA）：直接给.idea中的每个子项目添加指向deploy/.env文件的环境变量

   先关闭IDEA，运行：

   ```bash
   ./scripts/dev/sync-idea-env.ps1
   ```

   运行后所有默认的spring boot运行配置皆可运行

   - 方法二：为每个子服务创建独立的运行配置

   运行：

   ```bash
   ./scripts/dev/setup-idea.ps1
   ```

   运行后会创建Taobay Local - XX的运行配置，直接运行即可，这种情况下不能使用IDEA在代码处直接运行

## 怎么部署单个服务？或者多个服务？(本地)

### 部署单个服务

#### 使用mvnw构建并运行

以下命令都在项目根目录执行。以商品服务为例，在 PowerShell 中运行：

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am package
java -jar backend/services/product/target/product-service-0.0.1-SNAPSHOT.jar
```

另开一个终端运行 `curl.exe http://localhost:9114/actuator/health`

#### 使用docker compose部署

先执行上面的打包命令，不用运行 JAR。启动商品容器并查看状态：

```powershell
docker compose -f deploy/compose.yaml up -d --build product
docker compose -f deploy/compose.yaml ps
```

### 同时部署多个服务

#### 使用docker compose部署

例如同时启动商品服务和网关。用完后，最后一条命令只停止这两个容器：

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl "services/product,gateway" -am package
docker compose -f deploy/compose.yaml up -d --build product gateway
docker compose -f deploy/compose.yaml stop product gateway
```

## 怎么写代码？

每次写代码前拉取远程master分支

第一次进入，请创建自己的分支，例如xxx-dev

```bash
git fetch origin
git switch -c xxx-dev origin/master
```

以后切回自己的分支，执行 `git fetch origin` 和 `git merge origin/master` 同步更新，不要在 master 分支直接修改。

## 怎么测试？

只测试商品服务用第一条，提交前验证整个后端用第二条：

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am test
.\backend\mvnw.cmd -f backend/pom.xml verify
```

## 怎么提交贡献？

运行提交命令，将更改提交到自己的分支

以商品服务为例，把文件路径、提交说明和分支名换成自己的：

```bash
git status --short
git add -- backend/services/product
git diff --cached
git commit -m "feat(product): 支持查询商品详情"
git push -u origin xxx-dev
```

然后在github提交PR，等待CI/CD运行

如果运行成功，等待我来合并

如果运行失败，则检查失败日志，在自己的分支修改后重新提交，直到成功

如果确认是CI/CD本身的问题，可以在描述中声明，我会更改CI/CD后审阅

修改开发文档时，请在同一个 PR 中同步更新中文和英文版，保持命令、链接和接口说明一致，并区分译文与中文原文。
