# 商品检索（search-service）

职责：用户搜索与筛选、管理端的商品检索列表。只提供查询，不修改商品主数据。

设计接口前缀：`/mall4cloud_search`。接口表中的代表路径或路径族：ua/search、m/search/page。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.search.SearchApplication`。
- 默认端口：9108；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/search -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
