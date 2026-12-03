# 消费者（user-service）

职责：注册、个人资料、地区和收货地址。登录由 auth 提供；积分接口待补充设计。

设计接口前缀：`/mall4cloud_user`。接口表中的代表路径或路径族：ua/user/register、user_addr、area/list。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.user.UserApplication`。
- 默认端口：9105；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/user -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
