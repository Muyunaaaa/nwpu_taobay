# 后端开发

**简体中文** | [English](README.en.md)

JDK 17 或 21。IDEA 打开仓库，链接本目录 pom.xml 并重新加载 Maven；Project SDK 和 Maven Runner 使用同一 JDK。构建命令在本目录执行，首次运行需要联网。

## 先跑商品服务

1. 在 IDEA 运行 ProductApplication。无需启动网关、Docker 或其他服务。
2. 打开 http://localhost:9114/actuator/health，应看到状态 UP。
3. 修改商品模块不需要重启其他服务。各模块入口及端口见[服务清单](../docs/service-map.md)。

## 命令行

```powershell
.\mvnw.cmd -pl services/product -am package
java -jar services/product/target/product-service-0.0.1-SNAPSHOT.jar
```

全部测试和打包：`.\mvnw.cmd package`；macOS/Linux 使用 `sh ./mvnw` 替换命令前缀。父工程本身不启动。每个模块的 Dockerfile 使用该模块 target 里的可执行 JAR，先打包再构建镜像。

## 服务内结构

- src/main/java/com/nwpu/taobay/<模块名>：启动类所在根包，后续业务代码放在其子包内。
- src/main/resources/application.yml：名称、端口与本地配置；auth、user 已配置 MySQL，运行时需要数据库密码与可用的数据库。
- src/test/java：随机端口启动应用并检查 HTTP 健康状态。

auth、user 测试通过 Testcontainers 各自启动临时 MySQL 8.4，需要可用的 Docker 兼容容器运行时，无需加载 deploy/.env。其他模块的现有测试不依赖数据库，详见[测试说明](../tests/README.md)。

## 网关

运行 GatewayApplication，默认端口 8080。/mall4cloud_product/** 等十组路径原样转发；目标地址可由 PRODUCT_URL 等变量覆盖。健康检查是应用自己的 /actuator/health，不是对全部下游的聚合检查。业务接口尚未开发，访问这些路径可能得到 404。当前无生产鉴权，不要直接暴露公网。
