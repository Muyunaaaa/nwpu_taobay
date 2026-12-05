# 文件与素材（biz-service）

**简体中文** | [English](README.en.md)

职责：对象存储、素材上传与文件分组。只管文件，不负责商品、头像等业务归属。

设计接口前缀：`/mall4cloud_biz`。接口表中的代表路径或路径族：ua/oss、m/attach_file、m/attach_file_group。这些业务接口尚未实现。

- IDEA 入口：`com.nwpu.taobay.biz.BizApplication`。
- 默认端口：9000；可通过 `SERVER_PORT` 修改。
- 已实现：`GET /actuator/health`。
- 从 backend 目录单独构建：`.\mvnw.cmd -pl services/biz -am package`。
- [服务边界与待设计接口](../../../docs/service-map.md)。


## 注册短信适配边界

依据[概要设计 §5.4.2（第 110 页）](../../../docs/网上商城系统--概要设计说明书.pdf#page=110)，biz 承担物理短信发送；验证码生命周期属于 auth。

内部接口 `POST /internal/sms/registration` 接收 `phone`、`code`、`validForSeconds`（固定 600），校验 `X-Registration-Service-Token`（环境变量 `REGISTRATION_SERVICE_TOKEN`，至少 32 字符），成功返回 204，认证失败 403，格式错误 400，供应商未配置或发送失败 503。该接口不在网关公开路由中，生产环境应使用私网/TLS；正文及验证码不得写入日志。

`RegistrationSmsSender` 是供应商适配接口：供应商确认接收发送请求后才允许返回；故障须抛出异常。目前 PDF 未指定供应商，仓库也没有供应商凭据，**尚未提供生产适配实现**。不使用假发送器冒充发送成功；假发送器仅用于测试。接口路径和 DTO 是补充实现契约，不是原文接口表内容。

## 接口原文对照

以下为两份文档的设计记录，不代表已经实现。按调用端和原表序号保留重复路径；地址仅合并排版空白，保留原文端口、拼写和重复斜杠。两表都未逐项声明 HTTP 方法。相关业务章节是场景对照，不替代接口契约。

### 用户端

#### 用户端 #4 · 获取上传文件所需的token

**设计原文**（§4.1.1，[PDF 第 85 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=85)）：`http://localhost:9101/mall4cloud_biz/ua/oss/info` ｜ 获取上传文件所需的token

**需求原文**（接口表 #4，[PDF 第 111 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111)）：`http://localhost:9101/mall4cloud_biz/ua/oss/info` ｜ 获取上传文件所需的token

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 用户端 #5 · 上传文件接口

**设计原文**（§4.1.1，[PDF 第 85 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=85)）：`http://localhost:9101/mall4cloud_biz/ua/oss/upload_minio` ｜ 上传文件接口

**需求原文**（接口表 #5，[PDF 第 111 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111)）：`http://localhost:9101/mall4cloud_biz/ua/oss/upload_minio` ｜ 上传文件接口

本条以两份接口表的原文为准，未关联独立的功能章节。

### 商户端

#### 商户端 #5 · 保存上传文件记录

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000/mall4cloud_biz/m/attach_file` ｜ 保存上传文件记录

**需求原文**（接口表 #5，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9000/mall4cloud_biz/m/attach_file` ｜ 保存上传文件记录

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #6 · 获取上传文件记录列表

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000/mall4cloud_biz/m/attach_file/page` ｜ 获取上传文件记录列表

**需求原文**（接口表 #6，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9000/mall4cloud_biz/m/attach_file/page` ｜ 获取上传文件记录列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #7 · 更新文件记录

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000/mall4cloud_biz/m/attach_file/update_ile` ｜ 更新文件记录

**需求原文**（接口表 #7，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9000/mall4cloud_biz/m/attach_file/update_ile` ｜ 更新文件记录

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #8 · 删除上传文件记录

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000/mall4cloud_biz/m/attach_file` ｜ 删除上传文件记录

**需求原文**（接口表 #8，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9000/mall4cloud_biz/m/attach_file` ｜ 删除上传文件记录

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #9 · 店铺-文件分组获取列表

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000//mall4cloud_biz/m/attach_file_group/list` ｜ 店铺-文件分组获取列表

**需求原文**（接口表 #9，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9000//mall4cloud_biz/m/attach_file_group/list` ｜ 店铺-文件分组获取列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #10 · 店铺-文件获取

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件获取

**需求原文**（接口表 #10，[PDF 第 116 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件获取

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #11 · 店铺-文件保存

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件保存

**需求原文**（接口表 #11，[PDF 第 117 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件保存

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #12 · 店铺-文件更新

**设计原文**（§4.2.1，[PDF 第 91 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件更新

**需求原文**（接口表 #12，[PDF 第 117 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件更新

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 商户端 #13 · 店铺-文件删除

**设计原文**（§4.2.1，[PDF 第 91–92 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=91)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件删除

**需求原文**（接口表 #13，[PDF 第 117 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件删除

本条以两份接口表的原文为准，未关联独立的功能章节。

### 平台端

#### 平台端 #5 · 保存上传文件记录

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9000/mall4cloud_biz/m/attach_file` ｜ 保存上传文件记录

**需求原文**（接口表 #5，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9000/mall4cloud_biz/m/attach_file` ｜ 保存上传文件记录

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #6 · 获取上传文件记录列表

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9000/mall4cloud_biz/m/attach_file/page` ｜ 获取上传文件记录列表

**需求原文**（接口表 #6，[PDF 第 121 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9000/mall4cloud_biz/m/attach_file/page` ｜ 获取上传文件记录列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #7 · 更新文件记录

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9000/mall4cloud_biz/m/attach_file/update_ile` ｜ 更新文件记录

**需求原文**（接口表 #7，[PDF 第 121–122 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121)）：`http://localhost:9000/mall4cloud_biz/m/attach_file/update_ile` ｜ 更新文件记录

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #8 · 删除上传文件记录

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9000/mall4cloud_biz/m/attach_file` ｜ 删除上传文件记录

**需求原文**（接口表 #8，[PDF 第 122 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122)）：`http://localhost:9000/mall4cloud_biz/m/attach_file` ｜ 删除上传文件记录

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #9 · 店铺-文件分组获取列表

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group/list` ｜ 店铺-文件分组获取列表

**需求原文**（接口表 #9，[PDF 第 122 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group/list` ｜ 店铺-文件分组获取列表

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #10 · 店铺-文件获取

**设计原文**（§4.2.2，[PDF 第 98 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件获取

**需求原文**（接口表 #10，[PDF 第 122 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件获取

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #11 · 店铺-文件保存

**设计原文**（§4.2.2，[PDF 第 98–99 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=98)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件保存

**需求原文**（接口表 #11，[PDF 第 122 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件保存

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #12 · 店铺-文件更新

**设计原文**（§4.2.2，[PDF 第 99 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=99)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件更新

**需求原文**（接口表 #12，[PDF 第 122 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件更新

本条以两份接口表的原文为准，未关联独立的功能章节。

#### 平台端 #13 · 店铺-文件删除

**设计原文**（§4.2.2，[PDF 第 99 页](../../../docs/网上商城系统--概要设计说明书.pdf#page=99)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件删除

**需求原文**（接口表 #13，[PDF 第 122 页](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122)）：`http://localhost:9000/mall4cloud_biz/m/attach_file_group` ｜ 店铺-文件删除

本条以两份接口表的原文为准，未关联独立的功能章节。
