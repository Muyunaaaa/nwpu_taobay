# 测试与验收

**简体中文** | [English](README.en.md)

## GitHub CI

[Backend CI](../.github/workflows/backend-ci.yml) 在每个 PR 和每次推送到 master 时运行。一个名为 **Backend verification** 的检查依次使用 JDK 17 全量构建和测试后端，再用生成的 JAR 构建商品、网关两个容器并检查 HTTP 健康状态。网关路径转发由 Maven 测试验证。这不发布镜像，也不会部署线上商城。

`user` 和 `auth` 的数据库测试通过 Testcontainers 各自启动临时 MySQL 8.4。先启动 Docker，再从仓库根目录运行 `.\backend\mvnw.cmd -f backend/pom.xml -pl "services/user,services/auth" -am test`。无需启动 Compose 或加载 `deploy/.env`；首次运行需要下载测试镜像。数据库随测试进程清理。

注册依赖覆盖配置也由同一检查构建和启动：真实 MySQL、Redis、Leaf、auth、user、biz。`registration-infrastructure.py` 并发获取 2500 个 Leaf ID，覆盖多个号段，重启后再取 2500 个并检查未重用 ID；CI 还检查 Redis AOF 重启保留标记、内部接口鉴权，以及未配置短信供应商时明确返回 503。该检查不替换生产短信发送器，也不声称已经验证真实短信注册成功。

在隔离的注册测试栈中，可设置 `REGISTRATION_SERVICE_TOKEN` 后执行 `python3 tests/registration-infrastructure.py --state-file <临时路径>`；重启 Leaf 后，用同一路径增加 `--after-restart` 再执行。端口不同时用 `--leaf-url`、`--auth-url`、`--user-url`、`--biz-url` 指定地址。部署及已有数据库初始化步骤见[部署说明](../deploy/README.md)。

密码登录还由 `LoginFlowTests`（真实 MySQL/Redis，凭据 HTTP 测试服务）和 `CredentialEndpointTests`（真实 BCrypt）验证。CI 额外运行 `member-login.py`，在临时栈通过 Leaf 分配测试 ID、插入两个使用公开测试密码的 BCrypt 账号，跨真实 auth/user 校验登录、会员快照、审计、五次错误锁定、刷新和退出，最后删除测试账号与审计；随后停止 Redis，确认 auth、直连 user 和经网关的会员校验在存储故障时返回 503。此脚本仅用于一次性测试栈，不可对共享开发库或生产库运行；短信注册仍未完成。运行示例：`python3 tests/member-login.py --mysql-container <临时 MySQL 容器 ID>`，Podman 可增加 `--engine podman`，其他端口使用 `--auth-url`、`--user-url`、`--leaf-url`、`--gateway-url`。Redis 锁定数据随临时栈销毁。

会员授权由 `MemberAuthorizationTests` 验证本人数据隔离、外部身份头不可信、拒绝账号选择器、账号禁用/删除、未注册路径拒绝及依赖故障。auth 的内部会话校验测试使用真实 Redis 验证刷新、过期与退出立即失效。`member-login.py` 通过真实 auth/user/Leaf/网关验证两名会员只能读取本人资料、消费者不能访问商户接口、会员数据更新即时可见，以及刷新/退出后旧令牌被直连和网关访问共同拒绝。默认需要网关 8080；可用 `--gateway-url` 改端口。地址和完整 RBAC 仍待实现，不能据此宣称全部业务完成授权。
