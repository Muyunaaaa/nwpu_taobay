# 统一网关（gateway）

**简体中文** | [English](README.en.md)

职责：按请求前缀转发至各服务。当前用于本地联调，尚未接入鉴权和服务发现。

路由按原路径转发，后端不剥离前缀。

网关关闭本地 `FormContentFilter`，保留 PUT/PATCH/DELETE 表单正文与原始查询串，由目标服务校验；避免把 DELETE 正文改写成查询参数。商品删除功能需同时部署配套网关与商品服务。`ProductRouteTests` 验证固定长度和流式 DELETE 表单转发。

- IDEA 入口：`com.nwpu.taobay.gateway.GatewayApplication`。
- 默认端口：8080；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl gateway -am package`。
- [服务边界与待设计接口](../../docs/service-map.md)。
