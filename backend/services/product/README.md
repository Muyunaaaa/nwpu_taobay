# 商品与购物车（product-service）

职责：商品详情、SPU/SKU、属性、品牌、分类、库存锁定、购物车及金额计算。结算进入确认订单后由 order 负责；商品评价接口待补充。

设计接口前缀：`/mall4cloud_product`。接口表中的代表路径或路径族：a/shop_cart、admin/spu、admin/attr、admin/category。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.product.ProductApplication`。
- 默认端口：9114；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/product -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
