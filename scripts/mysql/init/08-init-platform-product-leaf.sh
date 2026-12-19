#!/usr/bin/env bash
(
  set -eu
  # Stop product writes AND Leaf before reseeding an existing installation.
  if [[ "${PRODUCT_CATALOG_ENABLED:-false}" != true ]]; then exit 0; fi
  [[ "${PRODUCT_DB_PASSWORD:-}" =~ ^[A-Za-z0-9]{24,}$ ]] || {
    echo "PRODUCT_DB_PASSWORD must be at least 24 alphanumeric characters." >&2
    exit 1
  }
  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<'SQL'
SET @brand_seed = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema='taobay_product' AND table_name='product_brand'),
    'SELECT GREATEST(COALESCE(MAX(brand_id),0)+1,5000000) INTO @brand_max FROM taobay_product.product_brand',
    'SET @brand_max=5000000');
PREPARE seed FROM @brand_seed;
EXECUTE seed;
DEALLOCATE PREPARE seed;
SET @attr_seed = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema='taobay_product' AND table_name='product_platform_attr'),
    'SELECT GREATEST(COALESCE(MAX(attr_id),0)+1,4000000) INTO @platform_attr_max FROM taobay_product.product_platform_attr',
    'SET @platform_attr_max=4000000');
PREPARE seed FROM @attr_seed;
EXECUTE seed;
DEALLOCATE PREPARE seed;
INSERT INTO taobay_leaf.leaf_alloc(biz_tag,max_id,step,description)
VALUES ('product_brand',@brand_max,1000,'Taobay brand IDs'),
       ('product_attr',@platform_attr_max,1000,'Taobay attribute IDs')
ON DUPLICATE KEY UPDATE max_id=GREATEST(max_id,VALUES(max_id));
SQL
)
