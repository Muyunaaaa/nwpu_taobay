#!/usr/bin/env bash
(
  set -eu
  # Enable explicitly with the catalog deployment override. Stop catalog writes AND Leaf first.
  if [[ "${PRODUCT_CATALOG_ENABLED:-false}" != true ]]; then exit 0; fi
  [[ "${PRODUCT_DB_PASSWORD:-}" =~ ^[A-Za-z0-9]{24,}$ ]] || {
    echo "PRODUCT_DB_PASSWORD must be at least 24 alphanumeric characters." >&2
    exit 1
  }
  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<'SQL'
SET @category_seed = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema='taobay_product' AND table_name='product_category'),
    'SELECT GREATEST(COALESCE(MAX(category_id),0)+1,3000000) INTO @category_max FROM taobay_product.product_category',
    'SET @category_max=3000000');
PREPARE seed FROM @category_seed;
EXECUTE seed;
DEALLOCATE PREPARE seed;
SET @attr_seed = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema='taobay_product' AND table_name='product_shop_attr'),
    'SELECT GREATEST(COALESCE(MAX(attr_id),0)+1,4000000) INTO @attr_max FROM taobay_product.product_shop_attr',
    'SET @attr_max=4000000');
PREPARE seed FROM @attr_seed;
EXECUTE seed;
DEALLOCATE PREPARE seed;
INSERT INTO taobay_leaf.leaf_alloc(biz_tag,max_id,step,description)
VALUES ('product_category',@category_max,1000,'Taobay category IDs'),
       ('product_attr',@attr_max,1000,'Taobay attribute IDs')
ON DUPLICATE KEY UPDATE max_id=GREATEST(max_id,VALUES(max_id));
SQL
)
