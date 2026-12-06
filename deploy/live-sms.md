# 用本人手机验证会员注册（Windows PowerShell）

## 1. 准备短信通道

开通阿里云「号码认证服务 → 短信认证」，确认计费、账户余额和可用的签名/注册模板。不是普通短信服务 SMS 的 SendSms 接口。模板须支持自定义 code，如果显示有效分钟数则使用 min。可选系统注册模板，以自己账号控制台为准。若控制台要求绑定测试手机号，先绑定本人号码。为联调单独建 RAM 用户，只授予 `dypns:SendSmsVerifyCode`（资源 `*`），生成其 AccessKey；不用主账号密钥。见[官方入门](https://help.aliyun.com/zh/pnvs/getting-started/sms-authentication-service-novice-guide)与[发送接口](https://help.aliyun.com/zh/pnvs/developer-reference/api-dypnsapi-2017-05-25-sendsmsverifycode)。

RAM 管理员在「权限管理 → 权限策略 → 创建权限策略 → 脚本编辑」创建下面的策略；随后在「身份管理 → 用户」找到 AccessKey 所属用户，添加此自定义策略（授权范围整个云账号）。仅创建策略但不授权给用户不会生效。普通短信的 `dysms:SendSms` 权限不能替代号码认证的接口权限。

```json
{"Version":"1","Statement":[{"Effect":"Allow","Action":"dypns:SendSmsVerifyCode","Resource":"*"}]}
```

## 2. 初始化

每台电脑安装并启动 Docker Desktop（Linux 容器，Compose 2.24+），使用 Windows PowerShell 5.1 或 PowerShell 7。使用本机 Docker Desktop 的默认构建器；脚本会按 Docker 的优先级检查 `DOCKER_CONTEXT`、`DOCKER_HOST` 或当前 context，只接受本机 named pipe / Unix socket，拒绝 TCP（包括回环地址）、SSH 和远程 named pipe。检查发生在接触 Docker daemon 和读取短信配置之前；随后固定已验证的地址执行，退出时恢复调用者环境。无需在本机安装 Java/Maven，脚本用 Java 17/Maven 容器打包。克隆包含本次改动的分支后，进入自己电脑的仓库目录（下面路径仅为示例）：

```powershell
Set-Location 'E:\@DevCode\nwpu_taobay'
.\scripts\registration\live-sms-stack.ps1 init
notepad .\deploy\.env.sms-test
```

数据库和内部通信密钥已生成。填末尾五项：`SMS_ACCESS_KEY_ID`、`SMS_ACCESS_KEY_SECRET`、`SMS_SIGN_NAME`（完整签名，不要自行添加括号）、`SMS_TEMPLATE_CODE`（模板编号）、`SMS_TEST_PHONE`（本人 11 位大陆手机号，不加 +86）。文件用 UTF-8 保存，不提交、不截图；已有配置不会被 init 覆盖。不要丢失或更换已有数据卷对应的数据库密码。这个本地配置不是生产凭据管理方案。

## 3. 启动，再发一条

```powershell
.\scripts\registration\live-sms-stack.ps1 start
.\scripts\registration\live-sms-stack.ps1 status
.\tests\manual\registration\test-live-registration.ps1
```

启动先检查环境并准备四个基础镜像：本地已有则复用，否则从 Docker Hub 下载，失败后自动尝试 Docker Official Images 在 public ECR 的同版本镜像并标记到本地标准名称。全程验证 TLS，两个仓库均失败会停止并提示检查 Docker Desktop 代理/证书。镜像准备好后，脚本用本地默认构建器构建，启动阶段禁止再次拉取镜像。

可在配置短信凭据之前单独执行 `.\scripts\registration\live-sms-stack.ps1 prepare`，只准备镜像，不启动服务、不发送短信。增加 `-RefreshImages` 可强制重新访问仓库，适合复查下载与备用源；默认无需刷新。失败后直接重跑即可复用已下载内容。

`scripts/registration/live-sms-stack.ps1` 始终是操作入口；`scripts/registration/lib/` 中的文件由它自动加载。真实短信人工验收入口位于 `tests/manual/registration/`。目录与用途见[脚本索引](../scripts/README.md)。

首次打包还需要访问 Maven Central 和 GitHub（Leaf 源码），Maven 使用独立缓存卷。脚本不能修复断网、被阻断的源或错误的云凭据；会在对应步骤报告失败。独立项目和测试数据卷不写普通开发库，但主机端口与普通部署相同；若冲突，请先正常停止占用端口的旧实例，不要删除数据卷。每台机器需单独 init 并填自己的短信凭据，不能复制他人的密钥文件。

按提示输入配置的、未注册过的手机号。输入 `SEND` 才调用网关请求一条可能计费的短信。收到手机短信后输入六位数字（含前导零），阅读并同意测试账号注册条款后输入 `YES`，设置与手机号不同的 6–20 位密码，至少含字母、数字、符号中的两类，不用其他网站的密码。

验收分别看两个结果：`204` 只是供应商已受理；**手机实际收信 + 输入收到的码 + `201: memberId=..., nextAction=LOGIN`** 才表明网关、auth/Redis、biz/真实供应商、user/Leaf/MySQL 的注册链路跑通。注册不返回登录令牌。成功后不要对同一号码重复发码来验证登录。

## 4. 排错和停止

发码 503 后先运行 `.\scripts\registration\live-sms-stack.ps1 diagnose`：只显示服务状态与脱敏供应商诊断，不会发送新短信。`Forbidden.NoPermission` 表示必须给当前 AccessKey 所属 RAM 用户授权上述操作；使用同一 AccessKey 时无需重建容器。若修改 AccessKey，则重新 start 加载配置。

已经通过 Taobay 成功发出验证码时，用 `.\tests\manual\registration\test-live-registration.ps1 -SkipSend` 在有效期内继续注册，避免再发一条短信。控制台手工发送的码不适用。

| 现象 | 下一步 |
|---|---|
| start 报配置缺失、端口占用 | 补全测试配置或停止冲突服务，不要打印完整 Compose 配置（含密钥）。 |
| PowerShell 提示禁止执行脚本 | 先阅读脚本，再在当前窗口执行 `Set-ExecutionPolicy -Scope Process Bypass`；仅对这个窗口生效。 |
| 镜像下载失败 | 自动备用源仍失败时检查 Docker Desktop 代理/网络/证书，再运行 prepare。不关闭 TLS。 |
| init 脚本换行报错 | Git 克隆会按 `.gitattributes` 使用 LF；若编辑器改成 CRLF，将提示的 `.sh` 文件改回 LF 后重跑。 |
| 发码 503 | 对照号码白名单、签名、模板、RAM 权限与阿里云发送记录；也检查 auth 的 Redis、biz 健康状态。超时不等于没发出去，先查发送记录。 |
| 发码 429、204 未收信 | 不要马上重发；前者是限流，后者检查运营商回执、手机拦截记录。 |
| 注册 400 / 409 | 400 检查密码与验证码，验证码有效 10 分钟；409 是本测试库已注册。 |
| 注册 503 | 检查 auth、Leaf、MySQL；消费成功后若取号或入库失败，需要修复服务后重新获取验证码。 |

用 `.\scripts\registration\live-sms-stack.ps1 stop` 移除本地测试项目容器及网络，保留数据卷。`stop`、`status`、`diagnose` 使用不含凭据的生命周期配置，即使 `.env.sms-test` 已删除或密钥被清空也能运行；不要直接用 `compose.sms-lifecycle.yaml` 启动服务。一次性 RAM AccessKey 测试后禁用。没有真实手机回执与 201，不标记真机验收已通过。
