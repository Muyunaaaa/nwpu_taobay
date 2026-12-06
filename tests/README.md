# 测试与验收

**简体中文** | [English](README.en.md)

## GitHub CI

本地短信启动脚本的镜像缓存、主源失败切换、双源失败、标记失败与强制刷新，可用 `powershell.exe -NoProfile -File tests/live-sms-images.Tests.ps1` 检查（PowerShell 7 也可执行）。六个场景通过替身模拟 Docker，不访问网络、不读取云凭据、不发送短信。真实环境准备检查用 `scripts/live-sms-stack.ps1 prepare`；首次运行步骤见[短信联调](../deploy/live-sms.md)。

[Backend CI](../.github/workflows/backend-ci.yml) 在每个 PR 和每次推送到 master 时运行。一个名为 **Backend verification** 的检查依次使用 JDK 17 全量构建和测试后端，再用生成的 JAR 构建商品、网关两个容器并检查 HTTP 健康状态。网关路径转发由 Maven 测试验证。这不发布镜像，也不会部署线上商城。

`user` 和 `auth` 的数据库测试通过 Testcontainers 各自启动临时 MySQL 8.4。先启动 Docker，再从仓库根目录运行 `.\backend\mvnw.cmd -f backend/pom.xml -pl "services/user,services/auth" -am test`。无需启动 Compose 或加载 `deploy/.env`；首次运行需要下载测试镜像。数据库随测试进程清理。

注册依赖覆盖配置也由同一检查构建和启动：真实 MySQL、Redis、Leaf、auth、user、biz。`registration-infrastructure.py` 并发获取 2500 个 Leaf ID，覆盖多个号段，重启后再取 2500 个并检查未重用 ID；CI 还检查 Redis AOF 重启保留标记、内部接口鉴权，以及未配置短信供应商时明确返回 503。该检查不替换生产短信发送器，也不声称已经验证真实短信注册成功。

在隔离的注册测试栈中，可设置 `REGISTRATION_SERVICE_TOKEN` 后执行 `python3 tests/registration-infrastructure.py --state-file <临时路径>`；重启 Leaf 后，用同一路径增加 `--after-restart` 再执行。端口不同时用 `--leaf-url`、`--auth-url`、`--user-url`、`--biz-url` 指定地址。部署及已有数据库初始化步骤见[部署说明](../deploy/README.md)。
