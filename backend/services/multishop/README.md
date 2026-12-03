# 店铺与运营（multishop-service）

职责：入驻、店铺信息、店员账号、平台与店铺的热搜及轮播配置。热搜配置不等于商品全文检索。

设计接口前缀：`/mall4cloud_multishop`。接口表中的代表路径或路径族：create、m/shop_user、admin/hot_search。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.multishop.MultishopApplication`。
- 默认端口：9103；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/multishop -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
