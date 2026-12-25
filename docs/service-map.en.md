# Requirements and service ownership

[简体中文](service-map.md) | **English**

The requirements specification (§3.3–3.5) groups work by user role; the system design (§4.1–4.2) identifies the owning service by URL prefix. The table is a design index, not a list of implemented endpoints. See each service for the source records.

| Service | Local port | Designed prefix | Responsibility and boundary |
|---|---:|---|---|
| [auth](../backend/services/auth/README.en.md) | 9101 | `/mall4cloud_auth` | Sign-in, sign-out, captcha and token refresh. Roles and consumer registration belong elsewhere. |
| [rbac](../backend/services/rbac/README.en.md) | 9102 | `/mall4cloud_rbac` | Roles, menus, routes and button-level permissions. Account profiles belong to their owning services. |
| [multishop](../backend/services/multishop/README.en.md) | 9103 | `/mall4cloud_multishop` | Shop onboarding, shop staff, featured searches and carousel images. Search queries belong to search. |
| [user](../backend/services/user/README.en.md) | 9105 | `/mall4cloud_user` | Registration, personal profiles, regions and shipping addresses. Login belongs to auth; points interfaces need further design. |
| [order](../backend/services/order/README.en.md) | 9106 | `/mall4cloud_order` | Confirm, submit, query, cancel and acknowledge receipt of orders. Cart operations belong to product. Fulfillment and after-sales contracts are pending. |
| [search](../backend/services/search/README.en.md) | 9108 | `/mall4cloud_search` | Search and filter storefront and management listings. This service does not change the product catalog. |
| [platform](../backend/services/platform/README.en.md) | 9112 | `/mall4cloud_platform` | Platform staff accounts and settings. Brands, shops and roles belong to product, multishop and rbac respectively. |
| [payment](../backend/services/payment/README.en.md) | 9113 | `/mall4cloud_payment` | Initiate payment, query payment state and receive notifications. Order state belongs to order. Refund channel contracts are pending. |
| [product](../backend/services/product/README.en.md) | 9114 | `/mall4cloud_product` | Product details, SPUs, SKUs, categories, brands, attributes, stock reservations, cart items and totals. Order confirmation belongs to order; review interfaces need further design. |
| [biz](../backend/services/biz/README.en.md) | 9000 | `/mall4cloud_biz` | Object storage, uploads, asset records and groups. The consuming service owns the link between a file and its product or account. |

## A purchase across services

1. A merchant publishes through product. A shopper finds the item through search and opens its product details.
2. Product owns cart contents and totals. Order confirms and submits the order and keeps a snapshot of the purchase.
3. Payment handles the channel and its notifications. Order updates its state from the outcome; duplicate notifications must not repeat the operation.

## Interfaces still to design

- Refunds (§3.3.14): order should own after-sales requests and payment should own channel refunds. Agree on states and idempotency keys.
- Points and reviews (§3.3.17–19): user should own the points ledger; product should own reviews, with purchase verification from order.
- Shipping (§3.4.7): order should own fulfillment and tracking. Confirming receipt does not cover merchant dispatch.
- Coupons and flash discounts (§3.2): ownership remains undecided; no separate marketing service has been specified.

Health checks, static gateway routing, member registration and password login, self-profile lookup, product detail lookup, original-price cart quotes and [SKU reservations](../backend/services/product/README.en.md#sku-reservations-product-db) are implemented. Order should call product when reserving, confirming or releasing stock. Orders, payments, their integration with product, product search, messaging and service discovery remain pending. See the service READMEs for merchant and platform accounts, login and permissions.
