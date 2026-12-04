# Platform administration (platform-service)

[简体中文](README.md) | **English**

Platform staff accounts and settings. Brands, shops and roles belong to product, multishop and rbac respectively.

- Entry point in IDEA: `com.nwpu.taobay.platform.PlatformApplication`.
- Default port: 9112 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/platform -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 29 | Get configuration | `http://localhost:9112/mall4cloud_platform/sys_config/info/{key}` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=123) |
| 30 | Save configuration | `http://localhost:9112/mall4cloud_platform/sys_config/save` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 31 | Get a platform account | `http://localhost:9112/mall4cloud_platform/sys_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 32 | Add a platform account | `http://localhost:9112/mall4cloud_platform/sys_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=100) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 33 | Update a platform account | `http://localhost:9112/mall4cloud_platform/sys_user/account` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 34 | Get current platform staff details | `http://localhost:9112/mall4cloud_platform/sys_user/info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 35 | List platform staff | `http://localhost:9112/mall4cloud_platform/sys_user/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 36 | Get platform staff by ID | `http://localhost:9112/mall4cloud_platform/sys_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 37 | Save platform staff details | `http://localhost:9112/mall4cloud_platform/sys_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 38 | Update platform staff details | `http://localhost:9112/mall4cloud_platform/sys_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 39 | Delete platform staff details | `http://localhost:9112/mall4cloud_platform/sys_user` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
