# 文件与素材（biz-service）

职责：对象存储、素材上传与文件分组。只管文件，不负责商品、头像等业务归属。

设计接口前缀：`/mall4cloud_biz`。接口表中的代表路径或路径族：ua/oss、m/attach_file、m/attach_file_group。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.biz.BizApplication`。
- 默认端口：9000；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/biz -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。
