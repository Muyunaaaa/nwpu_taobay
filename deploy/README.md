# 本地部署

此 Compose 只运行服务骨架，不启动数据库或注册中心。端口仅绑定本机。先在 backend 执行 `.\mvnw.cmd package`，然后在本目录执行：

```powershell
docker compose up --build -d product gateway
curl.exe http://localhost:9114/actuator/health
docker compose down
```

省略服务名可启动全部服务；重新发布某一个服务时，先打包该模块，再执行 `docker compose up --build -d --no-deps product`。不要同时在 IDEA 和容器中占用相同宿主机端口。
