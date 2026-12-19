#!/usr/bin/env bash
(
  set -eu
  # Stop ALL product writers AND Leaf (including other ID callers) before reseeding.
  # Restart Leaf afterwards so no cached segment allocated before recovery can be reused.
  if [[ "${PRODUCT_CATALOG_ENABLED:-false}" != true ]]; then exit 0; fi
  [[ "${PRODUCT_DB_PASSWORD:-}" =~ ^[A-Za-z0-9]{24,}$ ]] || {
    echo "PRODUCT_DB_PASSWORD must be at least 24 alphanumeric characters." >&2
    exit 1
  }
  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<'SQL'
SET @spu_seed = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema='taobay_product' AND table_name='product_spu'),
    'SELECT GREATEST(COALESCE(MAX(spu_id),0)+1,6000000) INTO @spu_max FROM taobay_product.product_spu',
    'SET @spu_max=6000000');
PREPARE seed FROM @spu_seed;
EXECUTE seed;
DEALLOCATE PREPARE seed;
SET @sku_seed = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema='taobay_product' AND table_name='product_sku'),
    'SELECT GREATEST(COALESCE(MAX(sku_id),0)+1,7000000) INTO @sku_max FROM taobay_product.product_sku',
    'SET @sku_max=7000000');
PREPARE seed FROM @sku_seed;
EXECUTE seed;
DEALLOCATE PREPARE seed;
INSERT INTO taobay_leaf.leaf_alloc(biz_tag,max_id,step,description)
VALUES ('product_spu',@spu_max,1000,'Taobay SPU IDs'),
       ('product_sku',@sku_max,1000,'Taobay SKU IDs')
ON DUPLICATE KEY UPDATE max_id=GREATEST(max_id,VALUES(max_id)),step=1000;
SQL
)
