# Products and carts (product-service)

[简体中文](README.md) | **English**

Product details, SPUs, SKUs, categories, brands, attributes, stock reservations, cart items and totals. Order confirmation belongs to order; review interfaces need further design.

- Entry point in IDEA: `com.nwpu.taobay.product.ProductApplication`.
- Default port: 9114 (override with SERVER_PORT).
- Implemented: health checks, product detail queries, merchant categories/sales attributes and platform catalog management.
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

## Merchant categories and sales attributes (product-db)

Based on [requirements §3.4.3–4 (pages 53–59)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=53), [design §3.4.4–5 (pages 61–62)](../../../docs/网上商城系统--概要设计说明书.pdf#page=61), interface table §4.2.1, §5.2/5.4.2 and security design §7. These are implemented backend contracts, not completion of product publishing. Platform category requirements are in requirements §3.5.6 and design §3.5.7.

The PDFs do not individually define HTTP methods, DTOs, JSON fields, status codes, SQL table names or Leaf tags. The contracts below, `product_category` / `product_shop_attr`, audit/lock tables, platform `shopId=0`, string IDs and locking strategy are supplemental implementation decisions rather than PDF quotations.

### Identity and permissions

The merchant endpoints in this section require a merchant `Authorization: Bearer <token>`. Product calls RBAC's `/internal/merchant-permissions/check` through Feign with the independent login service secret, token, permission code and actual server method/path. RBAC checks the live merchant session and permissions. Returned staff, shop and credential version must be positive integer strings. Missing Bearer or invalid session returns 401, permission denial 403, missing service secret, malformed authorization result or dependency outages 503. Queries and mutations always use the trusted returned `shopId`, never a client-selected shop. A merchant role alone grants no business permission; provision resources, roles and staff assignments through the existing RBAC mechanisms.

Category permission codes are `product:category:read/list/platform-list/children/create/update/delete/status`; sales attribute codes are `product:attr:read/page/list/create/update/delete`. Here `read` means a single record; category `list/platform-list/children` bind to the shop tree, platform tree and parent-page endpoints, while attribute `page/list` bind to pagination and shop listing. Bind each to the actual method and full path listed below. A button name alone is insufficient. Writes serialize per shop inside a MySQL transaction and audit actor, shop, action, target, time and content. Failed auditing rolls back business writes. Platform provisioning uses a separate platform lock/audit and exposes no anonymous write endpoint.

### Category endpoints

All suffixes below are relative to `/mall4cloud_product/admin/category`:

| Method and suffix | Request/result |
|---|---|
| `GET /shop_categories` | Current shop's complete tree, with `{category,children}` nodes |
| `GET /platform_categories` | Complete platform tree, read-only |
| `GET /get_list_by_parent_id` | `parentId` defaults to `"0"`; `scope=SHOP` (default) or `PLATFORM`; `page=1`, `size=10`, size 1–100; returns `{records,total,page,size}` |
| `GET` base path | String `categoryId` query parameter; current shop only |
| `POST` base path | `{parentId,name,image,icon,sortOrder}`; returns the created category with a Leaf-issued ID |
| `PUT` base path | Creation fields plus string `categoryId`; returns the updated category |
| `DELETE` base path | `categoryId` query parameter; success is 200 with no body |
| `PUT /category_enable_or_disable` | `{categoryId,status}`, integer status 0/1; returns the updated category |

A category contains `categoryId`, `shopId`, `parentId` (`"0"` at the root), `name`, `image`, `icon`, `sortOrder`, `status`, `level`, string-array `path` and `effectiveStatus`. Name is required and limited to 255 Unicode characters. Image is required, icon optional, each address at most 2048 characters. Sort is nonnegative, default 1; peers sort by sort order then ID. Root level is 0, child level is parent+1, and paths include the node itself. New categories have status 1. Ordinary editing rejects `status`; use the dedicated status endpoint. Creation/editing also reject `shopId`, `scope`, `level`, `path` and `effectiveStatus`; creation rejects client `categoryId`.

Parents must belong to the same shop/platform domain. Self-parenting and moving beneath descendants are rejected. Categories with children cannot currently change parent (409), preventing stale descendant paths. Deleting categories with children or product references returns 409. Missing/cross-shop targets return 404; invalid formats, lengths or pagination return 400. Merchant categories support multiple levels with a supplemental technical limit of 32 levels (level 0–31), checked on creation and moves to keep tree responses serializable; platform provisioning allows at most three. Supplemental `effectiveStatus` is 0 if the node or an ancestor is disabled; descendant `status` values are retained.

Disabling a category atomically sets `published=false` on products bound to it or its descendants and audits the affected count. Moving a product category beneath a disabled ancestor likewise unpublishes corresponding products. Re-enabling a category does not automatically republish products; later product operations/review determine that. This recovery policy, refusal to move non-leaf categories and refusal to delete referenced categories are conservative supplemental contracts not individually prescribed by the source. Legacy products without explicit shop/category ownership are not guessed into a tenant. `ProductCategories.provisionPlatform` is a trusted Java provisioning seam whose caller must authenticate/authorize the platform operator. See auth/platform for the platform identity foundation; platform category HTTP CRUD is described below; merchants cannot modify platform categories.

### Shop sales attribute endpoints

All suffixes below are relative to `/mall4cloud_product/admin/attr`; only shop sales attributes are currently handled:

| Method and suffix | Request/result |
|---|---|
| `GET /page` | Optional `name` substring filter; `page=1`, `size=10` (1–100); returns `{records,total,page,size}` |
| `GET /get_shop_attrs` | Current shop's sales attribute array |
| `GET` base path | String `attrId` query parameter; returns one attribute |
| `POST` base path | `{"name":"颜色","description":"商品颜色","values":["红","蓝"]}`; returns `{"attrId":"..."}` |
| `PUT` base path | Creation fields plus string `attrId`; success is 200 with no body |
| `DELETE` base path | String `attrId` query parameter; success is 200 with no body |

Attributes contain `attrId`, `shopId`, `attrType:0`, `name`, `description`, ordered `values`, `createdAt` and `updatedAt`. Name is required, at most 20 Unicode characters. Description can be omitted as an empty string, at most 30 characters. At least one nonblank value is required, each at most 20 characters. Repeated values remove their earlier occurrence and append at the end, following merchant requirements. Attribute names are case-sensitive and unique per shop; duplicates return 409 (the uniqueness scope is supplemental). Unknown body fields and repeated/unknown query parameters are rejected. Client `shopId`, `attrType` or category bindings cannot elevate access. Invalid input returns 400, missing/cross-shop targets 404, database outages 503.

See the independent platform catalog section below for platform attributes and category queries. Sales attributes are not yet referenced by products/SKUs; later references must define update/deletion compatibility.

### Deployment and migrations

The `product-db` profile adds Flyway V4–V6, preserving V1–V3. V4 adds nullable shop/platform-category/shop-category columns to legacy SPUs, retaining unknown ownership as NULL, plus catalog lock/audit tables. V5/V6 create categories and the independent shop sales-attribute table. Public product detail paths, yuan response units and existing SKU price fields remain unchanged.

Apply optional [compose.catalog.yaml](../../../deploy/compose.catalog.yaml) **after** `compose.yaml` → `compose.product.yaml` → `compose.registration.yaml` → `compose.multishop.yaml` → `compose.rbac.yaml`. It explicitly supplies product's `LOGIN_SERVICE_TOKEN`, `RBAC_URL=http://rbac:9102` and `LEAF_URL=http://leaf:9115`, and enables catalog Leaf initialization. The default deployment does not automatically integrate existing Redis/RBAC/Leaf or grant catalog permissions. Prepare the independent database passwords/login secret and complete base database/Leaf initialization using the respective override instructions first.

New [06-init-product-catalog-leaf.sh](../../../scripts/mysql/init/06-init-product-catalog-leaf.sh) maintains Leaf tags `product_category` and `product_attr`. **Before running it in an existing environment, stop every product writer and Leaf, including other writers obtaining IDs from Leaf; restart Leaf/product afterward.** Initialization uses `max(existing business maximum ID+1, default starting point)` and preserves higher existing allocation watermarks through `GREATEST`. Defaults 3000000/4000000 and step 1000 are supplemental local parameters. Restoring backups requires checking catalog IDs and Leaf watermarks together, above every issued ID. Never delete/reset allocation rows or keep a Leaf process with an old cached segment running across initialization.

[08-init-platform-product-leaf.sh](../../../scripts/mysql/init/08-init-platform-product-leaf.sh) must run **after 06**, with `PRODUCT_CATALOG_ENABLED=true`. It initializes `product_brand` above the maximum brand ID (minimum 5000000, step 1000), and raises shared `product_attr` above the platform attribute maximum without lowering the watermark established from merchant attributes. Both scripts are required on existing installations before the first platform allocation; stop all product writers and Leaf first. New database volumes run them in filename order. The commands below cover catalog allocation; append `compose.platform.yaml` for platform/auth/RBAC deployment after preparing its independent database and secret.

```powershell
$catalogArgs = @('--env-file', 'deploy/.env', '-f', 'deploy/compose.yaml', '-f', 'deploy/compose.product.yaml', '-f', 'deploy/compose.registration.yaml', '-f', 'deploy/compose.multishop.yaml', '-f', 'deploy/compose.rbac.yaml', '-f', 'deploy/compose.catalog.yaml')
docker compose @catalogArgs config --quiet
docker compose @catalogArgs stop product leaf
docker compose @catalogArgs up -d --wait mysql
docker compose @catalogArgs exec -T mysql bash /docker-entrypoint-initdb.d/06-init-product-catalog-leaf.sh
docker compose @catalogArgs exec -T mysql bash /docker-entrypoint-initdb.d/08-init-platform-product-leaf.sh
docker compose @catalogArgs up -d --build leaf product
```

Complete initialization before the first allocation/write. No default merchant, role or catalog data is created. Consult auth/multishop/RBAC READMEs for login, authorization and base deployment. With Podman, Java 17 and isolated MySQL 8.4/Redis, full backend `verify` passed all 151 tests (45 in product), without failures or skips. HTTP contract tests exercise actual Feign clients against isolated upstream fixtures. Leaf initialization passed fresh-seed, restore-watermark advancement and repeated-run preservation checks; all six Compose overlays merged successfully. Real product→RBAC→auth→multishop and Leaf acceptance also passed, including CRUD, tenant/member isolation, separate query grants, immediate revocation and SQL audit rollback.

Product publishing/editing, management lists, yuan-to-fen entry and new product inventory rules remain pending. User-confirmed supplemental business rule (not an explicit PDF rule): successfully saved new products go directly on sale; products removed for violations still require a re-listing application. The original management list belongs to search at `/mall4cloud_search/m/search/page`; no `/spu/page` is added. Conflicting minimum-price naming, violation/review states, republication and SKU reference rules must be clarified with source traceability in the next increment.

## Platform product catalog (product-db)

Based on [requirements §3.5.4–6 (pages 80–90)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=80), [design §3.5.5–7 (pages 73–75)](../../../docs/网上商城系统--概要设计说明书.pdf#page=73) and platform interface table §4.2.2. This increment provides platform attribute, brand and category backends; product publishing and frontend flows remain unfinished. HTTP methods, DTOs, status codes, tables, permission codes, defaults and realm selection not prescribed by the source are supplemental contracts.

### Platform identity and shared paths

Shared `/admin/attr`, `/admin/category` and `/admin/brand/get_brand_by_category_id` paths explicitly select platform with `X-Actor-Type: PLATFORM`. Omitted headers or `MERCHANT` preserve merchant behavior; other values return 400. The header only selects authentication flow. Platform callers still need a real platform Bearer token: product calls independent `/internal/platform-permissions/check` for live token/code/method/path validation. Identity contains only string `staffId` and `credentialVersion`, never `shopId`. Catalog data `shopId:"0"` denotes storage scope, not identity. `/platform/brand` directly requires platform identity without the selector. Missing/invalid sessions return 401, denied grants 403, malformed authorization or dependency outages 503. Selecting a realm cannot elevate merchant/member tokens.

Configure independent platform RBAC resources: category codes `product:category:read/list/platform-list/children/create/update/delete/status`; attribute codes `product:attr:read/page/list/create/update/delete` plus `product:attr:category-list`; brand codes `product:brand:read/page/create/update/delete/status/category-list`. Identical codes are authorized separately per realm and bound to actual methods/full paths, without default roles/grants. Platform mutations share the global catalog lock and MySQL transaction with audits of the real platform operator; audit failure rolls back writes.

### Platform categories

Use the category table above for GET/POST/PUT/DELETE, status paths and fields; platform base-path operations target global categories. `GET /platform_categories` returns the global tree. Platform `GET /shop_categories` requires explicit positive integer string `shopId` and reads that shop's tree; merchant requests reject the parameter. Platform `GET /get_list_by_parent_id` defaults to global scope, accepting only omitted `scope` or `PLATFORM`. Existing merchant `SHOP`/`PLATFORM` read behavior remains.

Platform creation and updates enforce three levels (0–2), computing parent-derived level/path/effective state on the server. Names are required, at most 255 Unicode code points; images required, icons optional, sort defaults to 1 and is nonnegative. Nodes with children cannot change parent. Deletion returns 409 for children, SPU `platform_category_id`, platform attribute or brand references. Disabling a category, or moving it beneath a disabled ancestor, unpublishes products across all shops bound through `platform_category_id` to that category or descendants. Enabling does not republish them automatically. Conservative deletion/move/recovery policies are supplemental.

### Platform attributes

Platform realm GET/POST/PUT/DELETE `/admin/attr` and `/page` access independent platform attribute tables. Creation accepts `{name,description,attrType,searchType,values,categoryIds}`; updates add string `attrId`. Creation returns `{attrId}`; update/deletion return empty bodies. Records include these fields plus `attrId`, `shopId:"0"`, `createdAt`, `updatedAt`. Pagination/name substring filters follow the merchant table.

Names are required and limited to 20 Unicode code points; optional descriptions to 30. `attrType` defaults to 1 (basic), with 0 for sales. `searchType` defaults to 0, allows 0/1, and cannot be 1 for sales attributes. Basic attributes require at least one real platform category. Values are mandatory only for searchable basic attributes. Each supplied value must be nonblank and at most 20 code points. Duplicate values return 400 preserving the previous record, unlike merchant sales-attribute remove-and-append behavior. Category IDs are deduplicated and cannot reference shop categories. Defaults, backend duplicate handling and field contracts are supplemental.

`GET /admin/attr/get_attrs_by_category_id?categoryId=...&attrType=1` returns attributes bound to the specified platform category; `attrType` allows 0/1, default 1. Both realms independently require `product:attr:category-list`. Platform `GET /admin/attr/get_shop_attrs?shopId=...` requires an explicit positive shop ID and platform `product:attr:list` grant to read that shop's sales attributes. Merchants still read only their own and reject `shopId`. Platform attributes do not yet have SPU/SKU references; later publishing must define update/deletion compatibility.

### Brands

Paths below are relative to `/mall4cloud_product/platform/brand`, requiring platform identity:

| Method and suffix | Request/result |
|---|---|
| `GET /page` | `page=1`, `size=10` (1–100); `{records,total,page,size}`, sorted by sort order then ID |
| `GET` base path | String `brandId`; returns brand details |
| `POST` base path | `{name,description,logo,firstLetter,sortOrder,categoryIds}`; returns `{brandId}` |
| `PUT` base path | Creation fields plus string `brandId`; empty success body |
| `DELETE` base path | String `brandId`; empty success body |
| `PUT /update_brand_status` | Required `Idempotency-Key` header and body `{brandId}` only; server toggles 0/1 and returns the brand; client `status` rejected |

Only the brand status endpoint requires `Idempotency-Key`, matching `[A-Za-z0-9._:-]{1,128}`; missing/invalid keys return 400. Automatic toggling follows the PDF; durable request deduplication is a supplemental retry contract. Use a new key for each intended operation and reuse the same key when retrying a lost response. For the same platform staff ID, key and brand, retries return the first complete persisted Brand snapshot without another toggle or audit, even after later edits, toggles or deletion. Reusing that staff/key pair for another brand returns 409. Status, audit and request snapshot commit in one transaction; failed transactions can retry with the same key. Records have no automatic expiry, and replay still requires current platform authentication and authorization.

Name/logo are required. The source has no name length maximum, so no business maximum is added; LONGTEXT retains physical limits. Optional description is limited to 30 Unicode code points, first letter to one uppercase A–Z, sort is nonnegative/default 0, and platform category associations are optional and deduplicated. New status=1 is supplemental; ordinary editing preserves state. Brands include the fields above, string `brandId`, integer `status` and creation/update times. `GET /mall4cloud_product/admin/brand/get_brand_by_category_id?categoryId=...` independently authorizes merchant/platform callers and returns enabled brands directly bound to the given platform category, ordered by sort/ID, without ancestor inference. Consumer `/ua/brand` APIs, image uploads and product-brand references remain unfinished; brand disabling does not claim to unpublish products.

### Migrations and verification boundary

Platform attribute and brand reads load category associations in batches of at most 500 records after reading their base rows, preserving record order and association order (attribute sort order/category ID; brand category ID).

Flyway V7 creates `product_platform_attr` and category links; V8 creates `product_brand` and category links; V9 (`V9__brand_status_idempotency.sql`) creates `product_brand_status_request` keyed by `(staff_id,request_key)`, storing the first complete response without a brand foreign key so deletion does not erase retry history. Published V1–V8 migrations remain unchanged. Brand IDs use Leaf `product_brand`; platform/merchant attributes share allocation tag `product_attr` while using separate tables. Also apply `compose.platform.yaml` and provision platform identities/grants as described in deployment docs. Platform catalog tests cover database rules, realm isolation, HTTP contracts and audit boundaries; see [test instructions](../../../tests/README.en.md#platform-product-catalog-checks).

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
