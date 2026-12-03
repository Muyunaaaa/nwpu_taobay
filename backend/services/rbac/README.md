# 角色权限（rbac-service）

职责：角色、菜单、菜单资源、路由和按钮权限。员工档案和后台账号由各自服务维护。

设计接口前缀：`/mall4cloud_rbac`。接口表中的代表路径或路径族：role、menu/route、menu_permission。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.rbac.RbacApplication`。
- 默认端口：9102；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/rbac -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
