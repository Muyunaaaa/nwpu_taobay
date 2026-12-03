# 支付（payment-service）

职责：发起支付、查询支付结果、接收支付通知。订单状态归 order；退款渠道接口待补充。

设计接口前缀：`/mall4cloud_payment`。接口表中的代表路径或路径族：pay/order、pay/isPay、notice/pay。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.payment.PaymentApplication`。
- 默认端口：9113；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/payment -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
