# Payments (payment-service)

[简体中文](README.md) | **English**

Initiate payment, query payment state and receive notifications. Order state belongs to order. Refund channel contracts are pending.

- Entry point in IDEA: `com.nwpu.taobay.payment.PaymentApplication`.
- Default port: 9113 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/payment -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 21 | Pay for an order | `http://localhost:9113/mall4cloud_payment/pay/order` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 22 | Check payment status by order number | `http://localhost:9113/mall4cloud_payment/pay/isPay/{orderIds}` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 23 | Receive an asynchronous payment notification | `http://localhost:9113//mall4cloud_payment/notice/pay/order` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
