# Products and carts (product-service)

[简体中文](README.md) | **English**

Product details, SPUs, SKUs, categories, brands, attributes, stock reservations, cart items and totals. Order confirmation belongs to order; review interfaces need further design.

- Entry point in IDEA: `com.nwpu.taobay.product.ProductApplication`.
- Default port: 9114 (override with SERVER_PORT).
- Health endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl services/product -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Product details (shopper interface #43)

`GET /mall4cloud_product/ua/spu/prod_info?spuId=1001` supports guest access. `spuId` is a positive integer product ID. The JSON response contains `spuId` as a string, `name`, `description`, `images` (`main`, `details`, and `thumbnails`), and `skus`. Each SKU contains `skuId` as a string, `specs`, `price` in Chinese yuan, and `availableStock`.

A published product returns `200`. A missing, malformed, or non-positive ID returns `400`. A missing or unpublished product returns `404`. Out-of-stock SKUs remain visible. The HTTP method, fields, and status codes define the first version of this API.

### Using MySQL

The `product-db` profile enables the dedicated `taobay_product` database. Flyway creates the product and SKU tables on startup. The API reads published products and their SKUs and returns the current price and available stock per SKU. The new database starts empty. Product entry, reviews, favorites, and promotions remain pending.

Add `PRODUCT_DB_PASSWORD` to `deploy/.env` using a distinct value of at least 24 letters and digits. This configuration reuses the existing MySQL instance and data volume. Run from the repository root:

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am package
$composeArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.product.yaml')
docker compose @composeArgs up -d --wait mysql
docker compose @composeArgs exec -T mysql bash /docker-entrypoint-initdb.d/02-create-product.sh
docker compose @composeArgs up -d --build --wait product
```

Run the initialization script explicitly for an existing MySQL volume. It can be rerun and preserves the existing account password. After enabling the database, run `curl.exe http://localhost:9114/actuator/health` to check the service and database connection. Product lookups return `404` until products have been entered.

The database integration test starts a temporary MySQL instance with Testcontainers and inserts test products. Start Docker and run `.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am test`. Compose and `.env` are optional for this test.

### Local demo

When running the JAR directly, you can opt into in-memory demo data. The example image URLs are placeholders. Run from the repository root:

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am package
java -jar backend/services/product/target/product-service-0.0.1-SNAPSHOT.jar --server.port=9116 --taobay.product.demo-data=true
```

Run `curl.exe -i "http://localhost:9116/mall4cloud_product/ua/spu/prod_info?spuId=1001"` in a second terminal. `9999` is an unknown product ID.

## Interface design records

These are design entries, not claims of implementation. The specifications do not consistently declare HTTP methods. Addresses below preserve source spelling, ports and duplicate slashes. Identical paths can represent different operations. Source links open the original Chinese PDF pages.

### Shopper

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 24 | Get product attributes | `http://localhost:9114/mall4cloud_product/ua/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 25 | List brands | `http://localhost:9114/mall4cloud_product/ua/brand/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 26 | List pinned brands | `http://localhost:9114/mall4cloud_product/ua/brand/top_brand_list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 27 | List recommended brands by category | `http://localhost:9114/mall4cloud_product/ua/brand/list_by_category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 28 | List categories under a pinned category | `http://localhost:9114/mall4cloud_product/ua/category/category_list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 29 | List all shop or platform categories | `http://localhost:9114/mall4cloud_product//ua/category/shop_category_list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=87) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 30 | Get my cart | `http://localhost:9114/mall4cloud_product/a/shop_cart/info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=113) |
| 31 | Get cart totals | `http://localhost:9114/mall4cloud_product/a/shop_cart/amount_info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 32 | Remove cart items | `http://localhost:9114/mall4cloud_product/a/shop_cart/delete_item` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 33 | Clear the cart | `http://localhost:9114/mall4cloud_product/a/shop_cart/delete_all` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 34 | Calculate prices | `http://localhost:9114/mall4cloud_product/a/shop_cart/chek_items` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 35 | Add or update cart items | `http://localhost:9114/mall4cloud_product/a/shop_cart/change_item` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 36 | Count cart items | `http://localhost:9114/mall4cloud_product/a/shop_cart/prod_count` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 37 | Get unavailable items in the cart | `http://localhost:9114/mall4cloud_product/a/shop_cart/expiry_prod_list` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 38 | List stock reservations | `http://localhost:9114/mall4cloud_product/a/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 39 | Get a stock reservation | `http://localhost:9114/mall4cloud_product/a/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=88) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 40 | Save a stock reservation | `http://localhost:9114/mall4cloud_product/a/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=89) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 41 | Update a stock reservation | `http://localhost:9114/mall4cloud_product/a/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=89) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=114) |
| 42 | Delete a stock reservation | `http://localhost:9114/mall4cloud_product/a/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=89) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |
| 43 | Get product details | `http://localhost:9114/mall4cloud_product/ua/spu/prod_info` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=89) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=115) |

### Merchant

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 27 | List attributes | `http://localhost:9114/mall4cloud_product/admin/attr/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 28 | Get an attribute | `http://localhost:9114/mall4cloud_product/admin/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 29 | Save an attribute | `http://localhost:9114/mall4cloud_product/admin/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 30 | Update an attribute | `http://localhost:9114/mall4cloud_product/admin/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 31 | Delete an attribute | `http://localhost:9114/mall4cloud_product/admin/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 32 | List attributes by category and attribute type | `http://localhost:9114/mall4cloud_product/admin/attr/get_attrs_by_category_id` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=93) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 33 | Get the shop’s sales attributes | `http://localhost:9114/mall4cloud_product/admin/attr/get_shop_attrs` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 34 | List brands by category | `http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 35 | List all shop categories | `http://localhost:9114/mall4cloud_product/admin/category/shop_categories` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 36 | List all platform categories | `http://localhost:9114/mall4cloud_product/admin/category/platform_categories` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=118) |
| 37 | List categories by parent ID | `http://localhost:9114/mall4cloud_product/admin/category/get_list_by_parent_id` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 38 | Enable or disable a category | `http://localhost:9114/mall4cloud_product/admin/category/category_enable_or_disable` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 39 | Get a category | `http://localhost:9114/mall4cloud_product/admin/category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 40 | Save a category | `http://localhost:9114/mall4cloud_product/admin/category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 41 | Update a category | `http://localhost:9114/mall4cloud_product/admin/category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=94) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 42 | Delete a category | `http://localhost:9114/mall4cloud_product/admin/category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 43 | Look up a product (SPU) | `http://localhost:9114/mall4cloud_product/admin/spu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 44 | Delete a product (SPU) | `http://localhost:9114/mall4cloud_product/admin/spu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 45 | Publish or unpublish a product | `http://localhost:9114/mall4cloud_product/m/spu/prod_status` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 46 | Update SPU information | `http://localhost:9114/mall4cloud_product/m/spu/update_spu_data` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 47 | Save a product (SPU) | `http://localhost:9114/mall4cloud_product/admin/spu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |
| 48 | Update a product (SPU) | `http://localhost:9114/mall4cloud_product/admin/spu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=95) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=119) |

### Platform

| No. | Operation | Address in the specification | Sources |
|---:|---|---|---|
| 40 | List attributes | `http://localhost:9114/mall4cloud_product/admin/attr/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 41 | Get an attribute | `http://localhost:9114/mall4cloud_product/admin/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 42 | Save an attribute | `http://localhost:9114/mall4cloud_product/admin/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 43 | Update an attribute | `http://localhost:9114/mall4cloud_product/admin/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=124) |
| 44 | Delete an attribute | `http://localhost:9114/mall4cloud_product/admin/attr` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=101) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 45 | List attributes by category and attribute type | `http://localhost:9114/mall4cloud_product/admin/attr/get_attrs_by_category_id` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 46 | Get the shop’s sales attributes | `http://localhost:9114/mall4cloud_product/admin/attr/get_shop_attrs` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 47 | List brands by category | `http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 48 | List all shop categories | `http://localhost:9114/mall4cloud_product/admin/category/shop_categories` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 49 | List all platform categories | `http://localhost:9114/mall4cloud_product/admin/category/platform_categories` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 50 | List categories by parent ID | `http://localhost:9114/mall4cloud_product/admin/category/get_list_by_parent_id` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 51 | Enable or disable a category | `http://localhost:9114/mall4cloud_product/admin/category/category_enable_or_disable` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 52 | Get a category | `http://localhost:9114/mall4cloud_product/admin/category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 53 | Save a category | `http://localhost:9114/mall4cloud_product/admin/category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 54 | Update a category | `http://localhost:9114/mall4cloud_product/admin/category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=102) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 55 | Delete a category | `http://localhost:9114/mall4cloud_product/admin/category` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=125) |
| 56 | List brands by category | `http://localhost:9114/mall4cloud_product/admin/brand/get_brand_by_category_id` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 57 | List stock reservations | `http://localhost:9114/mall4cloud_product/admin/sku_stock_lock/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 58 | Get a stock reservation | `http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 59 | Save a stock reservation | `http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 60 | Update a stock reservation | `http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 61 | Delete a stock reservation | `http://localhost:9114/mall4cloud_product/admin/sku_stock_lock` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 62 | Look up a product (SPU) | `http://localhost:9114/mall4cloud_product/admin/spu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 63 | Delete a product (SPU) | `http://localhost:9114/mall4cloud_product/admin/spu` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 64 | Publish or unpublish a product | `http://localhost:9114/mall4cloud_product/m/spu/prod_status` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 65 | Update SPU information | `http://localhost:9114/mall4cloud_product/m/spu/update_spu_data` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=103) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 66 | List brands | `http://localhost:9114/mall4cloud_product/platform/brand/page` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 67 | Add a brand | `http://localhost:9114/mall4cloud_product/platform/brand` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=126) |
| 68 | Update a brand | `http://localhost:9114/mall4cloud_product/platform/brand` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 69 | Delete a brand | `http://localhost:9114/mall4cloud_product/platform/brand` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 70 | Get a brand | `http://localhost:9114/mall4cloud_product/platform/brand` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |
| 71 | Enable or disable a brand | `http://localhost:9114/mall4cloud_product/platform/brand/update_brand_status` | [Design](../../../docs/网上商城系统--概要设计说明书.pdf#page=104) · [Requirements](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=127) |

The [Chinese edition](README.md) also reproduces the original specification passages, where available, with their section numbers and page references.
