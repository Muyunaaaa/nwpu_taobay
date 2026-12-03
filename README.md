<p align="center"><img src="docs/img/taobay-mark.svg" width="76" height="76" alt="淘贝购物袋标识"></p>
<h1 align="center">淘贝购物平台</h1>
<p align="center">一个连接消费者、商家与平台运营者的多商家购物平台项目。</p>
<p align="center"><strong>简体中文</strong> · <a href="README.en.md">English</a></p>
<p align="center"><a href="backend/README.md"><img alt="Java and Spring Boot" src="https://img.shields.io/badge/Java-Spring_Boot-24634F"></a> <a href="backend/gateway/README.md"><img alt="Spring Cloud Gateway" src="https://img.shields.io/badge/Spring_Cloud-Gateway-275775"></a> <a href="deploy/README.md"><img alt="Docker Compose" src="https://img.shields.io/badge/Docker-Compose-3C5470"></a></p>

**第一次来？** [看产品设计](docs/网上商城系统--软件需求规格说明书.pdf) · [在本机运行](DEVELOPMENT.md#start) · [参与贡献](DEVELOPMENT.md#contribute)

> **当前状态：后端可独立运行，商城尚未上线。** 仓库包含十个业务服务和一个网关，可验证启动、健康检查和请求转发。当前没有面向消费者的商城页面，也不能真实下单或付款。

## 谁会使用淘贝？

| 使用者 | 产品设计中的任务 |
|---|---|
| 消费者 | 搜索商品、比较规格、加入购物车，并查看订单和付款状态。 |
| 商家 | 发布商品、维护库存、管理店员，处理本店订单与发货。 |
| 平台管理员 | 管理入驻店铺、品牌与分类，为后台人员分配角色和权限。 |

## 一笔交易经过哪些服务？

下面是设计中的购物流程，不是在线演示。网关按请求路径找到对应的服务；购物车属于商品服务，只有确认下单才进入订单服务。

```mermaid
flowchart LR
    A["搜索商品 · search"] --> B["加入购物车 · product"]
    B --> C["确认下单 · order"]
    C --> D["支付 · payment"]
```

## 从哪里开始？

| 我想…… | 从这里开始 |
|---|---|
| 了解产品功能和页面 | [需求规格](docs/网上商城系统--软件需求规格说明书.pdf) · [概要设计](docs/网上商城系统--概要设计说明书.pdf) |
| 了解项目结构和技术选型 | [后端工程](backend/README.md) · [服务分工](docs/service-map.md) · [已用和规划中的技术](DEVELOPMENT.md#stack) |
| 运行、部署或验证项目 | [开发指南](DEVELOPMENT.md) · [本地部署](deploy/README.md) · [测试与验收](tests/README.md) |
| 反馈问题或贡献代码 | [提交反馈](https://github.com/Muyunaaaa/nwpu_taobay/issues) · [提交第一个 PR](DEVELOPMENT.md#contribute) |

反馈时请说明使用角色、预期结果与实际现象。截图请遮盖账号、地址和支付信息。

## 作者

Feng Yuyang · Zhao WenXuan · Sun Na · Li Zimeng
