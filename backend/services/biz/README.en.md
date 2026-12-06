# Files and assets (biz-service)

[简体中文](README.md) | **English**

Object storage, uploads, asset records and groups. The consuming service owns the link between a file and its product or account.

- Entry point in IDEA: `com.nwpu.taobay.biz.BizApplication`.
- Default port: 9000 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/biz -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Registration SMS adapter boundary (translation)

[Design §5.4.2 (page 110)](../../../docs/网上商城系统--概要设计说明书.pdf#page=110) assigns physical SMS delivery to biz. Auth owns the verification-code lifecycle.

Internal `POST /internal/sms/registration` accepts `phone`, `code`, `validForSeconds` (fixed at 600) and authenticates `X-Registration-Service-Token` (`REGISTRATION_SERVICE_TOKEN`, at least 32 characters). Responses are 204 on success, 403 for authentication failure, 400 for malformed messages and 503 for a missing provider or delivery failure. The gateway does not route this path. Use private networking/TLS in production; never log bodies or codes.

`RegistrationSmsSender` is the provider adapter contract: return only after the provider acknowledges the delivery request, and throw on failure. The PDF selects no provider and the repository has no provider credentials, so **no production adapter is supplied yet**. Fake senders are confined to tests. This path and DTO are supplemental implementation contracts, not entries from the original interface tables.

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 4 | Get an upload token | `http://localhost:9101/mall4cloud_biz/ua/oss/info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111) |
| 5 | Upload a file | `http://localhost:9101/mall4cloud_biz/ua/oss/upload_minio` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=85) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=111) |

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 5 | Save an upload record | `http://localhost:9000/mall4cloud_biz/m/attach_file` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 6 | List upload records | `http://localhost:9000/mall4cloud_biz/m/attach_file/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 7 | Update a file record | `http://localhost:9000/mall4cloud_biz/m/attach_file/update_ile` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 8 | Delete a file record | `http://localhost:9000/mall4cloud_biz/m/attach_file` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 9 | List shop file groups | `http://localhost:9000//mall4cloud_biz/m/attach_file_group/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 10 | Get a shop file group | `http://localhost:9000/mall4cloud_biz/m/attach_file_group` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=116) |
| 11 | Save a shop file group | `http://localhost:9000/mall4cloud_biz/m/attach_file_group` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 12 | Update a shop file group | `http://localhost:9000/mall4cloud_biz/m/attach_file_group` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |
| 13 | Delete a shop file group | `http://localhost:9000/mall4cloud_biz/m/attach_file_group` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=91) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=117) |

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 5 | Save an upload record | `http://localhost:9000/mall4cloud_biz/m/attach_file` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 6 | List upload records | `http://localhost:9000/mall4cloud_biz/m/attach_file/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 7 | Update a file record | `http://localhost:9000/mall4cloud_biz/m/attach_file/update_ile` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=121) |
| 8 | Delete a file record | `http://localhost:9000/mall4cloud_biz/m/attach_file` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 9 | List shop file groups | `http://localhost:9000/mall4cloud_biz/m/attach_file_group/list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 10 | Get a shop file group | `http://localhost:9000/mall4cloud_biz/m/attach_file_group` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 11 | Save a shop file group | `http://localhost:9000/mall4cloud_biz/m/attach_file_group` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=98) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 12 | Update a shop file group | `http://localhost:9000/mall4cloud_biz/m/attach_file_group` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |
| 13 | Delete a shop file group | `http://localhost:9000/mall4cloud_biz/m/attach_file_group` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=99) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=122) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
