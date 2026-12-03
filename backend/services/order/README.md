# 订单（order-service）

职责：订单确认、提交、查询、取消及确认收货。购物车归 product；商家发货和售后接口待补充。

设计接口前缀：`/mall4cloud_order`。接口表中的代表路径或路径族：a/order/submit、p/myOrder。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.order.OrderApplication`。
- 默认端口：9106；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/order -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
