# 测试与验收

**简体中文** | [English](README.en.md)

## GitHub CI

[Backend CI](../.github/workflows/backend-ci.yml) 在每个 PR 和每次推送到 master 时运行。一个名为 **Backend verification** 的检查依次使用 JDK 17 全量构建和测试后端，再用生成的 JAR 构建商品、网关两个容器并检查 HTTP 健康状态。网关路径转发由 Maven 测试验证。这不发布镜像，也不会部署线上商城。
