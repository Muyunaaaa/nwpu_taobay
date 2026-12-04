# Shops and merchandising (multishop-service)

[简体中文](README.md) | **English**

Shop onboarding, shop staff, featured searches and carousel images. Search queries belong to search.

- Entry point in IDEA: `com.nwpu.taobay.multishop.MultishopApplication`.
- Default port: 9103 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/multishop -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 6 | List popular search terms | `http://localhost:9103/mall4cloud_multishop/ua/app/hot_search/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111) |
| 7 | List carousel images | `http://localhost:9103/mall4cloud_multishop/ua/index_img/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 8 | Get my shop details | `http://localhost:9103/mall4cloud_multishop/my_shop_detail` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 9 | Create a shop | `http://localhost:9103/mall4cloud_multishop/create` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 10 | Check for duplicate shop names | `http://localhost:9103/mall4cloud_multishop/ua/shop_detail/check_shop_name` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |
| 11 | Get shop header details | `http://localhost:9103/mall4cloud_multishop/ua/shop_detail/head_info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=86) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=112) |

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 14 | List carousel images | `http://localhost:9103/mall4cloud_multishop/admin/index_img/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 15 | Get a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 16 | Save a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 17 | Update a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 18 | Delete a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 19 | Get current shop staff details | `http://localhost:9103/mall4cloud_multishop/m/shop_user/info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 20 | List shop staff | `http://localhost:9103/mall4cloud_multishop/m/shop_user/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 21 | Save shop staff details | `http://localhost:9103/mall4cloud_multishop/m/shop_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 22 | Update shop staff details | `http://localhost:9103/mall4cloud_multishop/m/shop_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=92) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 23 | Delete a shop staff member | `http://localhost:9103/mall4cloud_multishop/m/shop_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 24 | Get a shop staff account | `http://localhost:9103/mall4cloud_multishop/shop_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 25 | Add a shop staff account | `http://localhost:9103/mall4cloud_multishop/shop_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 26 | Update a shop staff account | `http://localhost:9103/mall4cloud_multishop/shop_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 14 | Page through popular search terms | `http://localhost:9103//mall4cloud_multishop/admin/hot_search/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 15 | Get a popular search term | `http://localhost:9103//mall4cloud_multishop/admin/hot_search` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 16 | Add a popular search term | `http://localhost:9103//mall4cloud_multishop/admin/hot_search` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 17 | Update a popular search term | `http://localhost:9103//mall4cloud_multishop/admin/hot_search` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 18 | Delete a popular search term | `http://localhost:9103//mall4cloud_multishop/admin/hot_search` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 19 | List carousel images | `http://localhost:9103/mall4cloud_multishop/admin/index_img/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 20 | Get a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 21 | Save a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 22 | Update a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 23 | Delete a carousel image | `http://localhost:9103/mall4cloud_multishop/admin/index_img` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 24 | List shops | `http://localhost:9103/mall4cloud_multishop/platform/shop_detail/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 25 | Get shop details | `ttp://localhost:9103/mall4cloud_multishop/platform/shop_detail/info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 26 | Create a shop | `ttp://localhost:9103/mall4cloud_multishop/platform/shop_detail/create_shop` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 27 | Update a shop | `http://localhost:9103/mall4cloud_multishop/platform/shop_detail/update_shop` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 28 | Reset a shop password | `http://localhost:9103/mall4cloud_multishop/platform/shop_detail/reset_shop_password` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
