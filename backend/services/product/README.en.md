# Products and carts (product-service)

[简体中文](README.md) | **English**

Product details, SPUs, SKUs, categories, brands, attributes, stock reservations, cart items and totals. Order confirmation belongs to order; review interfaces need further design.

- Entry point in IDEA: `com.nwpu.taobay.product.ProductApplication`.
- Default port: 9114 (override with SERVER_PORT).
- Implemented: health checks, product detail queries, merchant categories/sales attributes and platform catalog management, merchant product entry/editing, quick editing, product deletion, publication/violation review, member carts and SKU reservations.
- Build from backend: `.\mvnw.cmd -pl services/product -am package`.
- [Service ownership and pending contracts](../../../docs/service-map.en.md).

## Product details (shopper interface #43)

`GET /mall4cloud_product/ua/spu/prod_info?spuId=1001` supports guest access. `spuId` is a positive integer product ID. The JSON response contains `spuId` as a string, `name`, `description`, `images` (`main`, `details`, and `thumbnails`), and `skus`. Each SKU contains `skuId` as a string, `specs`, `price` in Chinese yuan, and `availableStock`.

A published product returns `200`. A missing, malformed, or non-positive ID returns `400`. A missing or unpublished product returns `404`. Out-of-stock SKUs remain visible. The HTTP method, fields, and status codes define the first version of this API.

### Using MySQL

The `product-db` profile enables the dedicated `taobay_product` database. Flyway creates the product and SKU tables on startup. The API reads published products and their SKUs and returns the current price and available stock per SKU. The new database starts empty. Merchant product entry is described below; reviews, favorites and promotions remain pending.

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

See the independent platform catalog section below for platform attributes and category queries. Product-referenced sales attributes cannot be deleted; existing products retain snapshots as described below.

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
docker compose @catalogArgs exec -T mysql bash /docker-entrypoint-initdb.d/09-init-product-publication-leaf.sh
docker compose @catalogArgs up -d --build leaf product
```

Complete initialization before the first allocation/write. No default merchant, role or catalog data is created. Consult auth/multishop/RBAC READMEs for login, authorization and base deployment. With JDK 17 or 21 and a Docker-compatible runtime available, run `sh backend/mvnw -f backend/pom.xml -pl services/product -am test` from the repository root for product checks; run full backend `verify` before submission. Database/dependency tests use isolated environments. See [test instructions](../../../tests/README.en.md) for scope and execution; record results in the corresponding PR/CI.

Merchant product entry, management readback and editing are described below. Management lists and aggregate minimum prices remain pending; publication and violation review are described below. New products going directly on sale is a user-confirmed supplemental rule, not explicit PDF text.

## Platform product catalog (product-db)

Based on [requirements §3.5.4–6 (pages 80–90)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=80), [design §3.5.5–7 (pages 73–75)](../../../docs/网上商城系统--概要设计说明书.pdf#page=73) and platform interface table §4.2.2. This increment provides platform attribute, brand and category backends; product publishing and frontend flows remain unfinished. HTTP methods, DTOs, status codes, tables, permission codes, defaults and realm selection not prescribed by the source are supplemental contracts.

### Platform identity and shared paths

Shared `/admin/attr`, `/admin/category` and `/admin/brand/get_brand_by_category_id` paths explicitly select platform with `X-Actor-Type: PLATFORM`. Omitted headers or `MERCHANT` preserve merchant behavior; other values return 400. The header only selects authentication flow. Platform callers still need a real platform Bearer token: product calls independent `/internal/platform-permissions/check` for live token/code/method/path validation. Identity contains only string `staffId` and `credentialVersion`, never `shopId`. Catalog data `shopId:"0"` denotes storage scope, not identity. `/platform/brand` directly requires platform identity without the selector. Missing/invalid sessions return 401, denied grants 403, malformed authorization or dependency outages 503. Selecting a realm cannot elevate merchant/member tokens.

Configure independent platform RBAC resources: category codes `product:category:read/list/platform-list/children/create/update/delete/status`; attribute codes `product:attr:read/page/list/create/update/delete` plus `product:attr:category-list`; brand codes `product:brand:read/page/create/update/delete/status/category-list`. Identical codes are authorized separately per realm and bound to actual methods/full paths, without default roles/grants. Platform mutations share the global catalog lock and MySQL transaction with audits of the real platform operator; audit failure rolls back writes.

### Platform categories

Use the category table above for GET/POST/PUT/DELETE, status paths and fields; platform base-path operations target global categories. `GET /platform_categories` returns the global tree. Platform `GET /shop_categories` requires explicit positive integer string `shopId` and reads that shop's tree; merchant requests reject the parameter. Platform `GET /get_list_by_parent_id` defaults to global scope, accepting only omitted `scope` or `PLATFORM`. Existing merchant `SHOP`/`PLATFORM` read behavior remains.

Platform creation and updates enforce three levels (0–2), computing parent-derived level/path/effective state on the server. Names are required, at most 255 Unicode code points; images required, icons optional, sort defaults to 1 and is nonnegative. Nodes with children cannot change parent. Deletion returns 409 for children, SPU `platform_category_id`, platform attribute or brand references. Disabling a category, or moving it beneath a disabled ancestor, unpublishes products across all shops bound through `platform_category_id` to that category or descendants. Enabling does not republish them automatically. Conservative deletion/move/recovery policies are supplemental.

### Platform attributes

Platform realm GET/POST/PUT/DELETE `/admin/attr` and `/page` access independent platform attribute tables. Creation accepts `{name,description,attrType,searchType,values,categoryIds,required}`; updates add string `attrId`. Creation returns `{attrId}`; update/deletion return empty bodies. Records include these fields plus `attrId`, `shopId:"0"`, `createdAt`, `updatedAt`. Pagination/name substring filters follow the merchant table.

Names are required and limited to 20 Unicode code points; optional descriptions to 30. `attrType` defaults to 1 (basic), with 0 for sales. `searchType` defaults to 0, allows 0/1, and cannot be 1 for sales attributes. Basic attributes require at least one real platform category. Values are mandatory only for searchable basic attributes. Each supplied value must be nonblank and at most 20 code points. Duplicate values return 400 preserving the previous record, unlike merchant sales-attribute remove-and-append behavior. Category IDs are deduplicated and cannot reference shop categories. Defaults, backend duplicate handling and field contracts are supplemental.

`GET /admin/attr/get_attrs_by_category_id?categoryId=...&attrType=1` returns attributes bound to the specified platform category; `attrType` allows 0/1, default 1. Both realms independently require `product:attr:category-list`. Platform `GET /admin/attr/get_shop_attrs?shopId=...` requires an explicit positive shop ID and platform `product:attr:list` grant to read that shop's sales attributes. Merchants still read only their own and reject `shopId`. Product-referenced attributes cannot be deleted; catalog editing preserves snapshots and product editing revalidates them.

The supplemental boolean `required` defaults to false, is returned in platform attribute records and category queries, and can be true only for basic attributes. Full PUT omission resets it to false; it is independent of `searchType`.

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

Name/logo are required. The source has no name length maximum, so no business maximum is added; LONGTEXT retains physical limits. Optional description is limited to 30 Unicode code points, first letter to one uppercase A–Z, sort is nonnegative/default 0, and platform category associations are optional and deduplicated. New status=1 is supplemental; ordinary editing preserves state. Brands include the fields above, string `brandId`, integer `status` and creation/update times. `GET /mall4cloud_product/admin/brand/get_brand_by_category_id?categoryId=...` independently authorizes merchant/platform callers and returns enabled brands directly bound to the given platform category, ordered by sort/ID, without ancestor inference. Product-brand references and deletion protection are implemented; consumer `/ua/brand` APIs and image uploads remain unfinished; brand disabling does not claim to unpublish products.

### Migrations and verification boundary

Platform attribute and brand reads load category associations in batches of at most 500 records after reading their base rows, preserving record order and association order (attribute sort order/category ID; brand category ID).

Flyway V7 creates `product_platform_attr` and category links; V8 creates `product_brand` and category links; V9 (`V9__brand_status_idempotency.sql`) creates `product_brand_status_request` keyed by `(staff_id,request_key)`, storing the first complete response without a brand foreign key so deletion does not erase retry history. Published V1–V8 migrations remain unchanged. Brand IDs use Leaf `product_brand`; platform/merchant attributes share allocation tag `product_attr` while using separate tables. Also apply `compose.platform.yaml` and provision platform identities/grants as described in deployment docs. Platform catalog tests cover database rules, realm isolation, HTTP contracts and audit boundaries; see [test instructions](../../../tests/README.en.md#platform-product-catalog-checks).

## Merchant product entry, readback and editing (product-db)

Based on [requirements §3.4.5–6 (pages 60–64)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=60), [design §3.4.6–7 (pages 63–65)](../../../docs/网上商城系统--概要设计说明书.pdf#page=63) and merchant interface entries #43/#47–48. This increment provides backend entry, management-detail readback and full editing, without completing the whole publishing scenario or purchase flow. HTTP methods, DTOs, status codes, exact money representation, reference/concurrency policies and binding/combination/capacity limits not individually prescribed by the source are supplemental contracts.

### Endpoints and identity

`/mall4cloud_product/admin/spu` requires a real merchant Bearer token. RBAC checks live `product:spu:create/read/update` grants bound to actual `POST/GET/PUT` and full paths. Shop ownership comes from verified identity, never client-selected ownership; platform/member tokens cannot stand in for merchants.

| Method | Request/result |
|---|---|
| `POST` | Complete product body; returns string `{spuId}`; successful new saves go directly on sale (user-confirmed supplemental rule) |
| `GET` | Positive integer string query `spuId`; management details of this shop's product, including unpublished products |
| `PUT` | Complete body plus string `spuId`; replaces editable data while retaining publication state; 200 with an empty body |

Body fields are `name`, `sellingPoints`, `platformCategoryId`, `shopCategoryId`, optional `brandId`, nullable `sortOrder`, `mainImage`, ordered `carouselImages`, optional rich-text `description`, `basicAttributes`, `salesAttributes`, `skus`. All business IDs are positive integer strings. Title, selling points, main image and both categories are required; carousels require 1–9 images. Sort can be null or 0–32767 (the nonnegative lower bound is supplemental). No business text-length limits absent from the source are added; physical database capacities still apply. Uploads and rich-text editor UI are outside this increment.

`basicAttributes` is `[{attrId,value}]`: IDs must identify basic attributes directly associated with the selected platform category; values may be entered manually, without repeated IDs. Every basic attribute marked `required:true` requires a nonblank submitted value. `salesAttributes` is `[{attrId,values:[{value,image}]}]`, with at most two axes. Axes may reference this shop's sales attributes or platform sales attributes directly bound to the selected category. Values must belong to the relevant catalog. Axes/selected values cannot repeat, axis names cannot conflict, and only the first axis supports optional value images. Strict catalog binding, source discrimination and duplicate policies are supplemental.

At least one SKU is required. Each is `{skuId?,specs,price,marketPrice?,stock}`: `specs` maps sales-attribute IDs to selected values and must match selected axes exactly, with no repeated combination; a subset of the Cartesian product is allowed. With no axes, exactly one SKU with empty `specs` is required. Prices must be JSON numbers in yuan, not strings; selling price must be positive, optional market price nonnegative. Conversion must yield exact integer fen within signed 64-bit range, without rounding. Stock is a nonnegative 32-bit integer; total stock sums SKUs with a 64-bit overflow check. Per-SKU selling/market prices are stored separately in fen. **No SPU aggregate minimum-price field is defined yet:** the source calls minimum selling price the product “market price”, and that naming conflict awaits clarification.

Creation rejects client SKU IDs; Leaf allocates SPU/SKU IDs. Combination identity includes attribute source, ID and value; changing an attribute from platform to merchant with the same ID creates a new combination. Editing an existing specification combination must retain its old SKU ID; an old ID cannot change combinations or reduce stock. A genuinely changed combination can remove the old combination and omit the new ID for server allocation. Omitted old SKUs are deleted; retained IDs update their existing rows. Referenced SKUs that cannot be removed return 409. IDs from other products/shops are rejected. Full edits preserve publication state and cannot re-enable products removed for violations.

Requests reject unknown fields, duplicate JSON keys, trailing JSON and unknown/repeated query parameters. Clients cannot set `shopId`, `published` or aggregate stock. Invalid input/catalog bindings return 400, invalid identity 401, denied permissions 403, missing/cross-shop products or SKUs 404, reference conflicts 409, and authorization/Leaf/database failures 503.

### Management readback, references and concurrency

Management details include body fields, string `spuId`/`shopId`, boolean `published`, string `totalStock`, basic snapshots `{attrId,name,value}` and axis snapshots `{attrId,source,name,values}`. Management SKUs contain `skuId`, ID-keyed `specs`, yuan `price`/nullable `marketPrice`, string `priceFen`/nullable `marketPriceFen`, and integer `stock`. Fen and aggregate stock use strings to preserve JavaScript integer precision. New fields can be null on legacy records; ownership is not guessed. For legacy products with known shop ownership, management GET/PUT returns 409 if either `basic_attributes` or `sales_attributes` snapshot is missing, requiring explicit operator migration. Snapshot/SKU specification key or allowed-value mismatches also return 409. Attribute IDs are never guessed and old specifications are never silently discarded. Public details retain legacy yuan prices and name-keyed specifications. Existing public-detail DTOs, yuan prices and paths remain compatible; newly published products are readable there. Main images map to `images.main`, ordered carousels to `images.thumbnails`, rich text to `description`, and `detail_images` stays empty rather than being inferred from rich text; public SKU `specs` retain attribute-name keys.

Writes acquire global catalog then shop locks in fixed order within a MySQL transaction. Creation and edits to published products require both categories/all ancestors and any supplied brand to be enabled. Unpublished products may retain disabled categories/brands if they still exist with correct ownership/associations, and remain unpublished. Brands are optional and must be directly associated with the selected platform category when supplied. Product, SKUs, attribute snapshots/references and operator audits commit together; audit failure rolls back. Product-referenced brands, platform attributes and shop sales attributes cannot be deleted (409). Catalog edits preserve existing snapshots; later full product edits revalidate against the current catalog. Shared locking coordinates publication with category disabling.

### Migrations, allocation and scope

Flyway V10 adds selling points, brand/sort, total stock, attribute snapshots/references, expanded text/legacy yuan capacity and exact fen columns. New legacy fields remain nullable without invented ownership or fen values. V11 adds platform boolean `required` (stored as `required_flag`), default false, true only for basic attributes. This supplemental marker implements the source's important attributes independently of searchability; omission in a full PUT resets it to false.

[09-init-product-publication-leaf.sh](../../../scripts/mysql/init/09-init-product-publication-leaf.sh), enabled by `PRODUCT_CATALOG_ENABLED=true`, initializes `product_spu`/`product_sku` from existing maximum ID+1, minimum 6000000/7000000 and step 1000, preserving higher watermarks. Existing installations must stop all product writers and Leaf, initialize 06→08→09, and restart without retaining Leaf's cached segments. No sample products or grants are created.

SPU aggregate minimum prices, search management pagination, frontend and image uploads remain outside this increment. Management lists still belong to `/mall4cloud_search/m/search/page`; no `/spu/page` is added. See [test instructions](../../../tests/README.en.md).

## Merchant product quick editing (product-db)

Based on [requirements §3.4.5 (page 61)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=61), [design §3.4.6 (page 63)](../../../docs/网上商城系统--概要设计说明书.pdf#page=63) and merchant interface entry #46 (design page 95), using the original path `PUT /mall4cloud_product/m/spu/update_spu_data`. The HTTP method, partial-update DTO, permission and errors are supplemental contracts; the name, per-SKU selling-price/stock and sort requirements come from the source.

A real merchant Bearer token is required, with live RBAC authorization for `product:spu:update_data` bound to that exact method/path. Verified identity supplies shop ownership; client shop/operator selectors are rejected. Platform and member tokens cannot stand in for merchants.

The body is `{spuId,name?,sortOrder?,skus?:[{skuId,price?,stock?}]}`. IDs are positive integer strings and at least one change is required. Omitted fields remain unchanged; explicit `null` is invalid. Name must be nonblank. Sort is an integer from 0–32767, retaining the supplemental full-edit range. SKU changes must be a nonempty array of distinct existing SKU IDs belonging to this product, each with selling price or stock or both; a subset of SKUs may be submitted. Selling prices are positive JSON numbers in yuan, exactly convertible to signed 64-bit integer fen without rounding. Stock is a nonnegative 32-bit integer and cannot be lower than current stock read after locking. Stock changes recalculate total stock across all existing SKUs with overflow checking. Success returns 204 with an empty body; all responses use `Cache-Control: no-store`.

Live authorization precedes body parsing, including when the body is absent. Query parameters, unknown fields, duplicate JSON keys, trailing JSON, implicit coercion and empty updates are rejected. Invalid input returns 400, invalid identity 401, denied permission 403, missing/cross-shop products or SKUs 404, reduced stock or management conflicts such as incomplete legacy attribute snapshots 409, and authorization/database/transaction infrastructure failures 503. Quick editing retains the management readback requirement for explicit legacy migration rather than guessing missing attributes or SKU specifications.

Transactions use `READ_COMMITTED`, acquiring global catalog then shop locks before current-data reads. All SKU ownership checks precede stock validation so array order cannot change 404/409 precedence. All validation precedes writes; product/SKU changes and `SPU_QUICK_UPDATE` audit commit atomically, rolling back if audit fails. SKU identities, specifications, market prices, attribute references and publication state are preserved; unsubmitted catalog snapshots are not revalidated or rewritten. Subsequent cart reads use current prices and stock. No migration, Leaf tag or allocation call is added. Aggregate SPU minimum prices and search pagination remain pending; publication and violation review are described below. No frontend is connected. See [deployment grants](../../../deploy/README.en.md#merchant-product-quick-editing) and [test instructions](../../../tests/README.en.md#merchant-product-quick-edit-checks).

## Product deletion (product-db)

Based on [merchant requirements §3.4.5 (page 62)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=62), [platform requirements §3.5.7 (pages 91–93)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=91), [design §3.4.6 (page 63)](../../../docs/网上商城系统--概要设计说明书.pdf#page=63), and merchant entry #44/platform entry #63 (design pages 95/103), retaining `/mall4cloud_product/admin/spu`. Single-product deletion comes from the source; the HTTP method, identity separation, request, hard deletion, reference protection and errors below are supplemental implementation contracts.

`DELETE /mall4cloud_product/admin/spu?spuId=...` accepts exactly one `spuId` query parameter: a canonical positive integer string within signed 64-bit range. Unknown/repeated parameters and any body, including whitespace or JSON, are rejected. Live authorization precedes query/body validation; checks inspect the raw request and body framing, rejecting bodies already consumed by form filters. The gateway disables local form parsing to preserve bodies and must be deployed together with product. Success returns 204 with an empty body; all responses use `Cache-Control: no-store`. No `Idempotency-Key` is required. Repeating a successful deletion returns 404 without another audit.

Absent `X-Actor-Type` or explicit `MERCHANT` selects real merchant Bearer authentication; `PLATFORM` selects real platform Bearer authentication. Each realm separately checks live `product:spu:delete` authorization bound to exact `DELETE` and the full path. The selector grants no authority and never falls back between realms; member tokens cannot replace employee tokens. Verified identity supplies shop/operator identity; clients cannot select it. Merchants delete only their shop's products. Platform staff can delete across shops, including legacy products with unknown ownership. Prior unpublishing is not required. Owned legacy products can be deleted despite missing publication attribute snapshots; deletion does not invent or interpret missing snapshots. Unknown-owner legacy products return 404 to merchants.

`READ_COMMITTED` transactions acquire global catalog then actual shop locks in fixed order and reread ownership/SKUs after locking. Unknown-owner products use only the global lock. One transaction deletes the product's attribute references, all SKUs and SPU, and writes `SPU_DELETE` audit details retaining target shop and SKU IDs. Platform auditing records the real platform employee and includes target ownership in the details. Audit failure rolls back deletion. Product/SKU foreign-key references that prevent deletion return 409 and roll back the entire operation. Orders, carts, ADD receipts and category/brand/attribute definitions are retained. Deletion releases only this product's catalog references.

Public details return 404 after deletion. Cart snapshots, selection, quantity and delivery remain; subsequent reads report `PRODUCT_MISSING` and selected quotes return 409. Replaying the original ADD request returns its first response without recreating cart entries. Invalid input returns 400, invalid/foreign-realm identity 401, denied permission 403, absent/cross-shop products 404, reference conflicts 409, and authorization/database/transaction failures 503. Existing migrations and Leaf configuration suffice; no allocation call is added. Search lists, orders and frontend remain pending; publication and violation review are described below. See [deployment grants](../../../deploy/README.en.md#product-deletion) and [test instructions](../../../tests/README.en.md#product-deletion-checks).

## Product publication and violation re-listing review (product-db)

Based on [requirements §3.4.5 (pages 60–62)](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=60), [design §3.4.6 (page 63)](../../../docs/网上商城系统--概要设计说明书.pdf#page=63), [platform design §3.5.8 (page 76)](../../../docs/网上商城系统--概要设计说明书.pdf#page=76), merchant entry #45 and platform entry #64, retaining `/mall4cloud_product/m/spu/prod_status` (requirements pages 119/126, design pages 95/103). The source requires individual publication changes, viewing violation reasons and applying for re-listing. **Platform administrator review, approval immediately republishing, rejection retaining the original takedown reason, and merchant editing before reapplication are user-confirmed supplemental rules.** HTTP, DTO, state, revision, retry and storage details below are supplemental contracts. List filter numbers 0/1/2/3 are not persistent lifecycle codes.

### Endpoints, identity and responses

The shared status path uses existing `X-Actor-Type`: absent/`MERCHANT` verifies real merchant Bearer identity and restricts access to that shop; `PLATFORM` verifies independent platform Bearer identity. Each realm checks live exact permission, method and full path without realm fallback or client-selected shop/staff identity. Public/member interfaces cannot read moderation information.

| Method, path and permission | Request/result |
|---|---|
| `GET /mall4cloud_product/m/spu/prod_status`; `product:spu:status:read` | Exactly one canonical positive integer string query `spuId`, no body; returns status details |
| `PUT /mall4cloud_product/m/spu/prod_status`; `product:spu:status` | `{spuId,status:"PUBLISHED"\|"UNPUBLISHED"\|"VIOLATION",reason?}`; merchants may use only the first two; platform violation takedown requires a nonblank reason, forbidden for other actions; 204 |
| `POST /mall4cloud_product/m/spu/relisting_application`; `product:spu:relisting:apply` | Supplemental merchant-only path, absent/`MERCHANT` selector; `{spuId,contentRevision,applicationText}` returns current details with 200; `PLATFORM` returns 401 |
| `PUT /mall4cloud_product/platform/spu/relisting_review`; `product:spu:relisting:review` | Supplemental platform-only path requiring explicit `PLATFORM`; `{spuId,applicationNo,decision:"APPROVE"\|"REJECT",note?}`; rejection requires a note, approval allows an optional nonblank note; 204 |

IDs, revisions and application numbers use canonical decimal strings within signed 64-bit range; request revisions/review application numbers must be positive. Reasons, applications and review notes allow at most 1000 characters and must be nonblank when required. Writes accept JSON only, without query parameters, with a 16 KiB body limit; unknown/repeated fields, trailing JSON, explicit nulls and implicit coercion are rejected. Authentication precedes media/body parsing using the raw request. GET rejects bodies, including form/streamed bodies that must not become query parameters. Every response uses `Cache-Control: no-store`.

Details contain `spuId`, nullable `shopId`, `published`, `status` (`PUBLISHED/UNPUBLISHED/VIOLATION/PENDING_REVIEW`), string `contentRevision/applicationNo`, nullable string `submittedRevision`, boolean `applicationStale`, `violationReason/applicationText/reviewDecision/reviewNote`, and nullable ISO timestamps `requestedAt/reviewedAt`. The initial application counter is `"0"`; review decisions are `APPROVED/REJECTED` or null. Public detail/cart DTOs gain no internal moderation fields.

### Transitions, content revisions and retries

Ordinary publication revalidates enabled categories/ancestors, any brand, and current attribute snapshots/SKU consistency. Neither merchants nor platform staff can directly publish blocked/pending products (409). Ordinary unpublishing changes only `published`, preserving moderation/review metadata. Repeating an ordinary target state returns 204 without mutation/audit. Platform violation takedown sets `BLOCKED`, retains its reason, clears active submission/previous review data, and preserves the monotonic application counter. Repeating the same reason on an already blocked product changes nothing and adds no audit, retaining rejected application records.

Every successful full or quick edit increments `content_revision`, even when submitted values are unchanged, while retaining publication/moderation fields. Editing during review keeps the original application but sets derived `applicationStale=true`; platform staff cannot approve or reject stale content. Applications must match the current content revision, satisfy publishability checks, and be blocked or have a stale pending application. After rejection, a successful save creating a newer revision is required before reapplication; the system does not judge whether the correction is substantive. Submission increments the application number, records current revision/text, enters `PENDING` and stays unpublished. Repeating the pending application with the same revision/text returns its details without auditing; different text for that revision conflicts with 409.

Reviews must match the current application number and a submission revision equal to current content. Approval revalidates publishability, clears the violation reason, sets `CLEAR` and immediately publishes; it never enables categories or brands. Rejection sets `BLOCKED`, remains unpublished, retains the original violation reason/submission, and records a separate rejection note. Repeating the same decided application, decision and note returns 204 without auditing or changing subsequent ordinary unpublishing/edit results. A new violation clears the decision; a new application increments the counter. Old reviews cannot overwrite either. No `Idempotency-Key` is required.

All mutations use `READ_COMMITTED`, acquiring global catalog then actual shop locks and rereading after waits. State/revision changes and `SPU_STATUS_CHANGE/SPU_RELIST_APPLY/SPU_RELIST_REVIEW` audits commit atomically or roll back together; platform auditing retains real staff and target shop. Platform staff may read, unpublish or take down unknown-owner legacy products; merchants receive 404 for unknown-owner/cross-shop products. Publication, application and approval require known ownership and complete verifiable publication metadata, otherwise 409, without invented ownership/snapshots. Invalid input or unknown actor selector returns 400, wrong realm/invalid session 401, denied permission or merchant violation takedown 403, absent/cross-shop products 404, transition/stale-revision/catalog conflicts 409, and authorization/database/transaction faults 503.

### Migration and existing boundaries

Flyway V13 extends only `product_spu`: positive `content_revision` default 1, `moderation_state` `CLEAR/BLOCKED/PENDING` default `CLEAR`, and reason/application counter/revision/text/decision/note/timestamps. Database checks require blocked/pending products to be unpublished and pending records to have valid submission metadata. Legacy unpublished products remain `CLEAR+published=false` without inferred violations. `published` remains the public/cart visibility gate: blocked/pending products cannot be on sale; carts retain snapshots with existing `UNPUBLISHED` invalidity and selected quotes return 409. Category cascades change only `published`, preserving reasons, pending revisions and review data. Reenabling categories never automatically republishes products.

No database, Leaf tag or allocation call is added. Aggregate SPU minimum prices, search lists, orders and frontend remain pending. See [V13 deployment/grants](../../../deploy/README.en.md#product-publication-and-violation-review) and [test instructions](../../../tests/README.en.md#product-publication-and-violation-review-checks).

## Member cart foundation and SKU original-price quotes (product-db)

Based on [requirements §3.3.6–9](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=26), [design §3.3.6–9](../../../docs/网上商城系统--概要设计说明书.pdf#page=38) and user interface entries #30–37 (design page 88). This increment provides persistence, quantity changes, selection, deletion, counts, invalid-item reporting and current SKU original-price quotes; it does not complete order creation or discounted checkout. HTTP methods, DTOs, errors, delivery merging, idempotency, counting, selection, snapshots and money representation are supplemental contracts. Original records remain below.

### Identity, paths and requests

Paths are relative to `/mall4cloud_product/a/shop_cart` and require a real member `Authorization: Bearer <token>`. Every request, including idempotent replay, calls user's existing self-profile endpoint for live session and enabled-account validation. Member IDs come only from that result; clients cannot select member/shop identity, prices or totals. Merchant/platform tokens cannot substitute for members. Product does not access user's database. Dependency failures/malformed identities return 503; invalid/expired identities return 401.

| Method and suffix | Request/result |
|---|---|
| `GET /info` | No query parameters; own cart grouped as `shops:[{shopId,items}]`; legacy unknown shops use `shopId:null`, without invented shop names |
| `GET /amount_info` | No query parameters; quote selected items, returning `{items,selectedCount,originalAmountFen,pricingBasis:"ORIGINAL_PRICE"}` |
| `POST /change_item` | ADD: `{action:"ADD",spuId,skuId,quantity,deliveryMethod}`; SET: `{action:"SET",cartItemId,quantity,deliveryMethod}`; returns `{cartItemId,quantity}` |
| `POST /chek_items` | `{selected,cartItemIds:[...]}` or `{selected,all:true}`, mutually exclusive; persist selection and return a strict quote of current selected items; invalid items return 409 and roll back selection, retaining original `chek_items` spelling |
| `DELETE /delete_item` | Body `{cartItemIds:[...]}`, nonempty and without duplicates, for single/batch deletion |
| `DELETE /delete_all` | No body; clear only the current member's cart |
| `GET /prod_count` | No query parameters; returns `{count,validCount}` as string quantity sums, not row counts |
| `GET /expiry_prod_list` | No query parameters; `{items:[...]}` containing own currently invalid items/reasons, without automatic deletion |

All IDs are positive integer strings; `quantity` must be a positive 32-bit integer; zero never deletes implicitly. Explicit deletion follows UI confirmation. ADD merges by member/SKU (a stable SKU represents the SPU/specification combination), rechecking live inventory against the merged quantity. SET assigns an absolute quantity to an existing owned item. `deliveryMethod` must explicitly be `EXPRESS`, `LOCAL` or `PICKUP`, without a default. The same SKU merges even with different delivery, adopting the current explicit delivery while preserving existing selection. New items default to selected true, persisted in the database. Batch operations validate every item's ownership first; absent/foreign items return 404 and roll back the whole batch.

Only ADD requires `Idempotency-Key`, matching `[A-Za-z0-9._:-]{1,128}`. The member/key pair stores canonical input and the first `{cartItemId,quantity}` response. Identical replay returns that result without another addition or delivery change, even after product/cart-item deletion. Reusing a key for different input returns 409. New intentions require new keys; lost-response retries reuse the original. Replay still authenticates the current member. This supplemental contract prevents duplicate additions caused by network retries.

All cart endpoints reject query parameters. Bodies reject unknown fields, duplicate JSON keys, trailing JSON and implicit coercion. Invalid formats/enums, repeated IDs or missing ADD keys return 400; unavailable products, insufficient stock, idempotency conflicts or invalid quotes return 409; absent/foreign cart items return 404; database failures return 503. Both DELETE endpoints return 200 with empty bodies.

### Live validity, presentation and quotes

Items retain presentation snapshots without SPU/SKU foreign keys blocking merchant deletion. Reads/quotes check current product existence, SKU existence and SPU association, publication state, stock and price. `info` includes `shops` and string `count`/`validCount`/`selectedCount`. Each item includes `cartItemId`, `spuId`, `skuId`, nullable `shopId`, `name`/`mainImage`/`specs` (attribute names to values), quantity, delivery, selection, `valid`, `invalidReason`, string-or-null `unitPriceFen`/`subtotalFen`, and integer-or-null `availableStock`. When both product and SKU exist and are correctly associated, name, main image, shop and specifications use current values; otherwise they fall back to presentation snapshots. Unit prices and stock are returned only for correctly associated SKUs, so `SKU_MISMATCH` never exposes another product’s price or inventory. Invalid items may display a trustworthy readable unit price, but `subtotalFen` is null. Snapshots never determine prices/inventory. `count` includes invalid quantities; `validCount` sums valid quantities; `selectedCount` sums selected quantities.

Reasons are `PRODUCT_MISSING`, `SKU_MISSING`, `SKU_MISMATCH`, `UNPUBLISHED`, `INSUFFICIENT_STOCK`, `PRICE_UNAVAILABLE`. For legacy SKUs without `price_fen`, existing yuan prices are converted exactly to positive integer fen. Nonpositive or nonintegral-fen prices are unavailable rather than rounded or replaced with zero.

Quotes multiply live SKU unit prices by quantities in integer fen and return monetary/aggregate quantity strings to preserve JavaScript precision, independently of SPU minimum-price naming. Any selected invalid item makes `amount_info` return 409 without silently omitting it. Empty selection returns zero count/original amount. `chek_items` calculates prices as described by the source, with supplemental persistent selection. Any currently selected invalid item returns 409 and rolls back selection changes in the same transaction. `amount_info` independently reads the current selected quote. Quotes do not reserve/decrement stock, create orders or invent discounts, points, shipping or payable totals. Order submission must revalidate current prices and stock.

### Persistence, deployment and verification scope

All cart responses use `Cache-Control: no-store`. Cart transactions use `READ_COMMITTED`; operations reading catalog state acquire member lock → global catalog lock → shop locks in ascending shop-ID order, avoiding stale snapshots established by pre-lock reads. This concurrency policy is supplemental.

Flyway V12 adds `product_member_cart_lock`, `product_member_cart_item` and `product_member_cart_request` tables in product's database, serializing each member's mutations. Internal auto-increment cart-item IDs are returned as strings, without new Leaf tags or changes to existing business-ID initialization. Product deletion does not erase snapshots or first ADD responses. Display/count queries join current product data in bulk, and counts skip specification decoding. Batch selection/deletion validates all ownership before updating or deleting in batches of at most 500 items; any failure rolls back the whole operation. Product reaches user through `USER_URL` (local default `http://localhost:9105`, Compose `http://user:9105`); user still needs auth/database connectivity and the existing login secret. No default members/cart data are added.

Use the existing product test commands; see [cart checks](../../../tests/README.en.md#member-cart-checks). Frontend login redirects/deletion confirmation, delivery fulfillment, promotions, coupons, shipping, points, invoices, addresses, orders and payment remain later work. This does not claim complete requirements §3.3.9 checkout.

## SKU reservations (product-db)

This section translates the Chinese contract for [requirements §§3.3.9–11 and 3.3.13](../../../docs/网上商城系统--软件需求规格说明书.pdf#page=28) and [design §4.1.1, pp. 88–89](../../../docs/网上商城系统--概要设计说明书.pdf#page=88). Operations #38–42 share `/mall4cloud_product/a/sku_stock_lock`. The project defines the methods, fields, authorization, states and retry rules.

| ID | Method | Caller and behavior |
|---|---|---|
| #38 | GET | Members list their own reservations, newest first with descending order number as a tie-breaker. Defaults to `page=1&size=20`, 1–100 per page |
| #39 | GET | Members use `?orderNo=ORD1001` without pagination. Missing or unowned orders return 404 |
| #40 | POST | The order service reserves all items atomically using the JSON below. Returns 200 and the reservation |
| #41 | PUT | The order service confirms payment with `{"orderNo":"ORD1001","status":"CONFIRMED"}`. Returns 204 |
| #42 | DELETE | On cancellation or payment failure the order service sends `?orderNo=ORD1001` without a body. Releases the hold, retaining history for retries. Returns 204 |

Replace the sample order, member and product IDs with real data.

```json
{"orderNo":"ORD1001","memberId":"51","items":[{"spuId":"101","skuId":"203","quantity":3}]}
```

Reads require `Authorization: Bearer <token>` and a live member check through user. Writes require the dedicated `X-Order-Service-Token` sent directly from order to product. The gateway strips this header. Order must derive members and items from verified orders and verify payment independently of the client. See [deployment](../../../deploy/README.en.md#sku-reservations).

Use a globally unique order number of 1–64 ASCII letters, digits, underscores or hyphens starting with a letter or digit. Use canonical positive decimal strings for member, SPU and SKU IDs. Include 1–100 distinct SKUs with positive 32-bit integer quantities. POST and PUT accept JSON up to 16 KiB without query parameters. Records include the three input fields plus `status`, `createdAt`, `expiresAt` and `updatedAt`. Retrying the same order, member and items in any order returns the current record without extending the deadline or reopening a terminal reservation. Order must check the status and deadline.

Reservation moves sellable units into `LOCKED` stock. Details and carts use sellable units. Merchant edits use physical stock, the sum of available and reserved units. A reserved SKU cannot be removed. Payment moves the order to `CONFIRMED` and deducts reserved units and the product total without reducing available units again. Cancellation (`RELEASED`) and timeout (`EXPIRED`) restore availability once. Refunds after confirmation require a separate return workflow. Cart quotes do not reserve stock.

The 30-minute window starts at the first reservation using database time. A worker checks up to 100 overdue orders every 30 seconds. Late confirmation fails even before the next sweep. Reconfirming a confirmed order and releasing an already released or expired order return 204. Invalid input returns 400, invalid member sessions 401, invalid service credentials 403, missing orders 404, insufficient stock, unpublished products, SKU mismatch, conflicting retries or state conflicts 409, and missing write configuration or unavailable dependencies 503. Any failed item rolls back the entire transaction.

Product manages inventory only. Order creation, payment verification, order timeout handling and cross-service compensation need future order and payment integration. See [reservation checks](../../../tests/README.en.md#sku-reservation-checks).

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
