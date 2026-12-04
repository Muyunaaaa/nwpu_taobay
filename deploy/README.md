# 当前docker部署什么？

**简体中文** | [English](README.en.md)
1. 所有的jar服务
2. mysql
# 本地部署
## 对于Windows
### 安装docker desktop
如果使用windows系统，需要下载docker desktop
启动后，需要安装WSL子系统
输入`docker --version`查看是否同时出现client和server的信息，如果没有出现，请安装对应的wsl
> https://github.com/microsoft/WSL/releases
### 启动compose
注意，要启动docker compose之前，必须在目录下有.env配置文件，为了保证安全性，需要自行创建并配置。
> 可以使用https://www.lddgo.net/string/randompassword 生成随机密码，密码要求设为不同的、至少 24 位、仅含英文字母和数字的随机密码。
示例.env:
```txt
MYSQL_ROOT_PASSWORD = 你设置的密码
USER_DB_PASSWORD = 你设置的密码
AUTH_DB_PASSWORD = 你设置的密码
```
```bash
docker compose --env-file deploy/.env -f deploy/compose.yaml config --quiet # 配置检查
docker compose --env-file deploy/.env -f deploy/compose.yaml up -d # 启动全部镜像
docker compose --env-file deploy/.env -f deploy/compose.yaml ps # 检查运行状态
docker compose --env-file deploy/.env -f deploy/compose.yaml down # 停止
```
## 对于linux
待补充

# 部署至真实环境
待补充
