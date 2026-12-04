# Product search (search-service)

[简体中文](README.md) | **English**

Search and filter storefront and management listings. This service does not change the product catalog.

- Entry point in IDEA: `com.nwpu.taobay.search.SearchApplication`.
- Default port: 9108 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/search -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 44 | List products with SPU, brand, category, attribute and shop information | `http://localhost:9108/mall4cloud_search/ua/search/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=89) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 45 | List products with SPU information | `http://localhost:9108/mall4cloud_search/ua/search/simple_page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=89) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 69 | List products | `http://localhost:9108/mall4cloud_search/m/search/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 92 | List products for administration | `http://localhost:9108/mall4cloud_search/m/search/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
