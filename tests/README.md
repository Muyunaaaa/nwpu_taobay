# 测试与验收

**简体中文** | [English](README.en.md)

## GitHub CI

[Backend CI](../.github/workflows/backend-ci.yml) 在每个 PR 和每次推送到 master 时运行。一个名为 **Backend verification** 的检查依次使用 JDK 17 全量构建和测试后端，再用生成的 JAR 构建商品、网关两个容器并检查 HTTP 健康状态。网关路径转发由 Maven 测试验证。这不发布镜像，也不会部署线上商城。

`user` 和 `auth` 的数据库测试通过 Testcontainers 各自启动临时 MySQL 8.4。先启动 Docker，再从仓库根目录运行 `.\backend\mvnw.cmd -f backend/pom.xml -pl "services/user,services/auth" -am test`。无需启动 Compose 或加载 `deploy/.env`；首次运行需要下载测试镜像。数据库随测试进程清理。
