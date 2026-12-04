# Roles and permissions (rbac-service)

[简体中文](README.md) | **English**

Roles, menus, routes and button-level permissions. Account profiles belong to their owning services.

- Entry point in IDEA: `com.nwpu.taobay.rbac.RbacApplication`.
- Default port: 9102 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/rbac -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 49 | List routes available to the signed-in account | `http://localhost:9102/mall4cloud_rbac/menu/route` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 50 | Get menu configuration | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 51 | Save a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 52 | Update a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 53 | Delete a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 54 | List menus and permissions by system type | `http://localhost:9102/mall4cloud_rbac/menu/list_with_permissions` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 55 | List menu IDs visible to the current account | `http://localhost:9102/mall4cloud_rbac/menu/list_menu_ids` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 56 | List menu resources | `http://localhost:9102/mall4cloud_rbac/menu_permission/list_by_menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 57 | Get a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 58 | Save a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 59 | Update a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 60 | Delete a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 61 | Get current permissions down to button level | `http://localhost:9102/mall4cloud_rbac/menu_permission/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=96) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 62 | Get current permissions down to button level | `http://localhost:9102/mall4cloud_rbac/menu_permission/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 63 | List roles | `http://localhost:9102/mall4cloud_rbac/role/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=120) |
| 64 | List roles | `http://localhost:9102/mall4cloud_rbac/role/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 65 | Get a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 66 | Save a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 67 | Update a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 68 | Delete a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=97) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 72 | List routes available to the signed-in account | `http://localhost:9102/mall4cloud_rbac/menu/route` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 73 | Get menu configuration | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 74 | Save a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 75 | Update a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 76 | Delete a menu | `http://localhost:9102/mall4cloud_rbac/menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 77 | List menus and permissions by system type | `http://localhost:9102/mall4cloud_rbac/menu/list_with_permissions` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 78 | List menu IDs visible to the current account | `http://localhost:9102/mall4cloud_rbac/menu/list_menu_ids` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 79 | List menu resources | `http://localhost:9102/mall4cloud_rbac/menu_permission/list_by_menu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 80 | Get a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 81 | Save a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 82 | Update a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 83 | Delete a menu resource | `http://localhost:9102/mall4cloud_rbac/menu_permission` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 84 | Get current permissions down to button level | `http://localhost:9102/mall4cloud_rbac/menu_permission/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=105) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 85 | Get current permissions down to button level | `http://localhost:9102/mall4cloud_rbac/menu_permission/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 86 | List roles | `http://localhost:9102/mall4cloud_rbac/role/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 87 | List roles | `http://localhost:9102/mall4cloud_rbac/role/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 88 | Get a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 89 | Save a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 90 | Update a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |
| 91 | Delete a role | `http://localhost:9102/mall4cloud_rbac/role` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=106) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=128) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
