# 开发与运行脚本

**简体中文** | [English](README.en.md) · [测试目录](../tests/README.md)

命令从仓库根目录运行。脚本按用途归类，`lib/` 中的文件由入口自动加载，不需要直接执行。

| 目录 | 用途 | 入口示例 |
|---|---|---|
| `dev/` | 本地启动单个后端服务、配置 IDEA | `./scripts/dev/dev.ps1 user` |
| `dev/lib/` | 服务发现与本地数据库环境配置的共享函数 | 由 `dev/` 下的入口加载 |
| `registration/` | 注册联调环境的初始化、镜像准备、启动、诊断、停止 | `./scripts/registration/live-sms-stack.ps1 status` |
| `registration/lib/` | 镜像下载与本机 Docker 端点检查 | 由 `live-sms-stack.ps1` 加载 |
| `mysql/init/` | MySQL 首次启动建库、Leaf 号段初始化 | 由 Compose 挂载到 MySQL 容器 |

## 日常开发

```powershell
./scripts/dev/dev.ps1 user
./scripts/dev/setup-idea.ps1
./scripts/dev/sync-idea-env.ps1
```

后两个命令是不同的 IDEA 配置方式，不需要连续执行：`setup-idea` 创建命名运行配置；`sync-idea-env` 为已有配置关联本地环境文件。详见[开发指南](../DEVELOPMENT.md)。

## 注册环境

```powershell
./scripts/registration/live-sms-stack.ps1 init
./scripts/registration/live-sms-stack.ps1 prepare
./scripts/registration/live-sms-stack.ps1 start
./scripts/registration/live-sms-stack.ps1 status
./scripts/registration/live-sms-stack.ps1 diagnose
./scripts/registration/live-sms-stack.ps1 stop
```

这些是按需使用的独立操作，完整步骤见[短信联调手册](../deploy/live-sms.md)。真实手机号发码与注册验收移到 `tests/manual/registration/test-live-registration.ps1`，执行前需确认可能产生的短信费用。

原来散放在 `scripts/` 根目录的 PowerShell 文件已迁移，旧路径不再保留入口。数据库脚本仍保持原有目录，既有数据卷和配置文件位置不变。
