# Orders (order-service)

[简体中文](README.md) | **English**

Confirm, submit, query, cancel and acknowledge receipt of orders. Cart operations belong to product. Fulfillment and after-sales contracts are pending.

- Entry point in IDEA: `com.nwpu.taobay.order.OrderApplication`.
- Default port: 9106 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/order -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 12 | Get my order details | `http://localhost:9106/mall4cloud_order/p/myOrder/order_detail` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 13 | Count my orders by status | `http://localhost:9106/mall4cloud_order/p/myOrder/order_count` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 14 | Search my orders | `http://localhost:9106/mall4cloud_order/p/myOrder/search_order` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 15 | Cancel an order | `http://localhost:9106/mall4cloud_order/p/myOrder/cancal/{orderId}` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 16 | Confirm receipt | `http://localhost:9106/mall4cloud_order/p/myOrder/receipt/{orderId}` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 17 | Delete an order | `http://localhost:9106/mall4cloud_order/p/myOrder/{orderId}` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 18 | Prepare an order | `http://localhost:9106/mall4cloud_order/a/order/confirm` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 19 | Submit the order and return its payment reference | `http://localhost:9106/mall4cloud_order/a/order/submit` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 20 | Get order payment details | `http://localhost:9106/mall4cloud_order/a/order/order_pay_info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
