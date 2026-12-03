<p align="center"><img src="docs/img/taobay-mark.svg" width="76" height="76" alt="Taobay shopping bag mark"></p>
<h1 align="center">Taobay Marketplace</h1>
<p align="center">A multi-vendor marketplace project for shoppers, merchants and platform operators.</p>
<p align="center"><a href="README.md">简体中文</a> · <strong>English</strong></p>
<p align="center"><a href="backend/README.md"><img alt="Java and Spring Boot" src="https://img.shields.io/badge/Java-Spring_Boot-24634F"></a> <a href="backend/gateway/README.md"><img alt="Spring Cloud Gateway" src="https://img.shields.io/badge/Spring_Cloud-Gateway-275775"></a> <a href="deploy/README.md"><img alt="Docker Compose" src="https://img.shields.io/badge/Docker-Compose-3C5470"></a></p>

**New here?** [Explore the product design](docs/网上商城系统--软件需求规格说明书.pdf) · [Run locally](DEVELOPMENT.md#start) · [Contribute](DEVELOPMENT.md#contribute)

> **Status: runnable backend, no live storefront.** The repository contains ten business services and a gateway. You can start the applications, check their health and verify request routing. There is no shopper-facing UI or real checkout yet.

## Who is Taobay for?

| Role | Intended tasks |
|---|---|
| Shoppers | Find products, compare variants, add items to a cart and track orders and payments. |
| Merchants | Publish products, maintain stock, manage shop staff and fulfill orders. |
| Platform operators | Manage shops, brands and categories, and assign permissions to staff. |

## How a purchase fits together

This diagram shows the intended shopping journey, not a working checkout. The gateway routes each request to the service that owns it. The product service owns the cart; the order service takes over when the shopper confirms the order.

```mermaid
flowchart LR
    A["Find a product · search"] --> B["Add to cart · product"]
    B --> C["Place order · order"]
    C --> D["Pay · payment"]
```

## Where to go next

The detailed guides and original specifications are in Chinese.

| I want to… | Start here |
|---|---|
| Understand the product and its screens | [Requirements](docs/网上商城系统--软件需求规格说明书.pdf) · [System design](docs/网上商城系统--概要设计说明书.pdf) |
| Explore the repository and architecture | [Backend](backend/README.md) · [Service ownership](docs/service-map.md) · [Current and planned stack](DEVELOPMENT.md#stack) |
| Run, deploy or verify the project | [Development guide](DEVELOPMENT.md) · [Local deployment](deploy/README.md) · [Testing](tests/README.md) |
| Report a problem or contribute | [Open an issue](https://github.com/Muyunaaaa/nwpu_taobay/issues) · [Submit a pull request](DEVELOPMENT.md#contribute) |

When reporting a problem, include your role, what you expected and what happened. Redact account details, addresses and payment information from screenshots.

## Authors

Feng Yuyang · Zhao WenXuan · Sun Na · Li Zimeng
