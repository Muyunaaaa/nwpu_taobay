# 平台管理（platform-service）

职责：平台后台账号与系统配置。平台页面上的品牌、店铺、角色操作分别归 product、multishop、rbac。

设计接口前缀：`/mall4cloud_platform`。接口表中的代表路径或路径族：sys_user、sys_config。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.platform.PlatformApplication`。
- 默认端口：9112；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/platform -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
