# 身份认证（auth-service）

职责：登录、退出、刷新令牌、验证码。不负责角色授权或消费者注册。

设计接口前缀：`/mall4cloud_auth`。接口表中的代表路径或路径族：ua/login、ua/login_out、ua/captcha。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.auth.AuthApplication`。
- 默认端口：9101；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/auth -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
